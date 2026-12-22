"""
Tests for `trust_store`: which certificate authorities the app's Python trusts on a phone.

On a phone, Chaquopy makes `ssl.SSLContext.set_default_verify_paths` load the CA list it bundled,
and Chaquopy 16.1.0's still trusts the roots behind the eMudhra key compromise
(GHSA-6q48-6c7w-9gw2 / CVE-2026-144304).
The `stale_chaquopy` fixture rebuilds that situation here: the platform list is certifi's, less one
root so the two can be told apart, plus the two refused roots exactly as Chaquopy 16.1.0 shipped them.

Contexts are built with `set_default_verify_paths` directly, or with `load_default_certs` routed to
it, because that is all Android does. On Windows `load_default_certs` also reads the system store,
which would make the answer depend on the machine running the tests.
"""

from __future__ import annotations

import json
import os
import ssl
import subprocess
import sys
from pathlib import Path

import certifi
import pytest

import trust_store

RESOURCES = Path(__file__).resolve().parents[1] / "resources"

REFUSED = set(trust_store.DISTRUSTED_ROOTS)

STALE_ROOTS = (RESOURCES / "certificates" / "distrusted-roots.pem").read_text(encoding="ascii")

CERTIFIS = certifi.contents()

CERTIFIS_ROOTS = {trust_store.fingerprint(der) for der in trust_store.certificates_in(CERTIFIS)}


@pytest.fixture
def stale_chaquopy(monkeypatch):
    """Make the platform's CA list Chaquopy 16.1.0's kind: one root behind, plus the two refused."""
    behind = trust_store.certificates_in(CERTIFIS)[1:]
    stale = "".join(ssl.DER_cert_to_PEM_cert(der) for der in behind) + STALE_ROOTS

    def chaquopys_verify_paths(context: ssl.SSLContext) -> None:
        context.load_verify_locations(cadata=stale)

    # Also undoes whatever trust_store.install() sets, because monkeypatch restores the original.
    monkeypatch.setattr(ssl.SSLContext, "set_default_verify_paths", chaquopys_verify_paths)
    monkeypatch.setattr(
        ssl.SSLContext, "load_default_certs",
        lambda context, purpose=ssl.Purpose.SERVER_AUTH: context.set_default_verify_paths())
    return stale


def _trusted_by(context: ssl.SSLContext) -> set[str]:
    return {trust_store.fingerprint(der) for der in context.get_ca_certs(binary_form=True)}


def _default_context() -> ssl.SSLContext:
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
    context.set_default_verify_paths()
    return context


def test_the_fixture_reproduces_the_stale_list(stale_chaquopy):
    # Without this the tests below could pass against a list that never held the roots at all.
    assert REFUSED <= _trusted_by(_default_context())


def test_the_fixture_carries_exactly_the_refused_roots():
    found = {trust_store.fingerprint(der) for der in trust_store.certificates_in(STALE_ROOTS)}

    assert found == REFUSED


def test_installing_drops_the_refused_roots(stale_chaquopy):
    trust_store.install()

    trusted = _trusted_by(_default_context())

    assert not REFUSED & trusted
    # certifi's list, all of it: not the platform's with two roots taken out.
    assert trusted == CERTIFIS_ROOTS
    assert len(trusted) > 100


def test_the_refused_roots_are_dropped_even_if_certifi_brought_them_back(
        stale_chaquopy, monkeypatch):
    monkeypatch.setattr(certifi, "contents", lambda: stale_chaquopy)

    trust_store.install()

    assert not REFUSED & _trusted_by(_default_context())


def _pem(body: str) -> str:
    return f"-----BEGIN CERTIFICATE-----\n{body}\n-----END CERTIFICATE-----\n"


def _unreadable() -> str:
    raise FileNotFoundError("cacert.pem")


@pytest.mark.parametrize("contents", [
    pytest.param(_unreadable, id="its file cannot be read"),
    pytest.param(lambda: CERTIFIS + _pem("A"), id="bad base64"),
    pytest.param(lambda: CERTIFIS + _pem("bm90IGEgY2VydGlmaWNhdGU="), id="OpenSSL will not load it"),
    pytest.param(lambda: "not a bundle", id="no certificates in it"),
    pytest.param(None, id="not installed"),
])
def test_a_certifi_that_cannot_be_used_costs_only_the_newer_list(
        stale_chaquopy, monkeypatch, contents):
    """The platform's list instead, less the refused roots - and no exception into main.py."""
    if contents is None:
        monkeypatch.setitem(sys.modules, "certifi", None)
    else:
        monkeypatch.setattr(certifi, "contents", contents)
    platforms = _trusted_by(_default_context())

    count = trust_store.install()

    trusted = _trusted_by(_default_context())
    assert trusted == platforms - REFUSED
    assert len(trusted) == count > 100


def test_nothing_changes_when_neither_list_can_be_used(monkeypatch):
    def loads_nothing(context: ssl.SSLContext) -> None:
        """What a platform without a CA list does."""

    monkeypatch.setattr(ssl.SSLContext, "set_default_verify_paths", loads_nothing)
    monkeypatch.setattr(certifi, "contents", lambda: "not a bundle")

    assert trust_store.install() == 0

    assert ssl.SSLContext.set_default_verify_paths is loads_nothing


def test_findmys_apple_context_gets_the_installed_list(stale_chaquopy):
    from findmy.util import tls

    trust_store.install()
    tls.apple_trust_context.cache_clear()
    try:
        trusted = _trusted_by(tls.apple_trust_context())
    finally:
        tls.apple_trust_context.cache_clear()

    assert not REFUSED & trusted
    # FindMy.py's own addition, which gsa.apple.com chains to, is still there.
    assert tls.APPLE_ROOT_CA_SHA256.hex() in trusted


def test_it_installs_only_on_android(stale_chaquopy, monkeypatch):
    monkeypatch.delattr(trust_store.sys, "getandroidapilevel", raising=False)
    assert not trust_store.install_on_android()
    assert REFUSED <= _trusted_by(_default_context())

    monkeypatch.setattr(trust_store.sys, "getandroidapilevel", lambda: 34, raising=False)
    assert trust_store.install_on_android()
    assert not REFUSED & _trusted_by(_default_context())


# What Chaquopy does before the app's first import, then that import. In a process of its own because
# both halves happen once per process: aiohttp builds its contexts when it is first imported.
_START_AS_ON_A_PHONE = """
import json, ssl, sys

import certifi

stale = certifi.contents() + sys.argv[1]
ssl.SSLContext.set_default_verify_paths = lambda self: self.load_verify_locations(cadata=stale)
ssl.SSLContext.load_default_certs = lambda self, purpose=None: self.set_default_verify_paths()
sys.getandroidapilevel = lambda: 34

if sys.argv[2] == "damaged":
    certifi.contents = lambda: "not a bundle"

import main
import aiohttp.connector
import trust_store

context = aiohttp.connector._SSL_CONTEXT_VERIFIED
print(json.dumps([trust_store.fingerprint(der) for der in context.get_ca_certs(binary_form=True)]))
"""


@pytest.mark.parametrize("certifis_state", ["intact", "damaged"])
def test_importing_main_on_a_phone_is_enough(certifis_state):
    """
    aiohttp's own context, built while `main` is imported, does not trust the refused roots.

    Fails if `trust_store` stops installing itself when imported, or if `main.py` imports it after
    something that brings in aiohttp. Nothing else here notices either.
    """
    # The path conftest.py set up, which is where the app's own modules are.
    environment = dict(os.environ, PYTHONPATH=os.pathsep.join(sys.path))
    ran = subprocess.run(
        [sys.executable, "-c", _START_AS_ON_A_PHONE, STALE_ROOTS, certifis_state],
        env=environment, capture_output=True, text=True, timeout=120)

    assert ran.returncode == 0, ran.stderr
    trusted = set(json.loads(ran.stdout.splitlines()[-1]))
    assert not REFUSED & trusted
    assert len(trusted) > 100


def test_the_pinned_certifi_no_longer_carries_the_refused_roots():
    """Fails if certifi is moved back to a version from before the eMudhra incident."""
    pinned = {trust_store.fingerprint(der)
              for der in trust_store.certificates_in(certifi.contents())}

    assert not REFUSED & pinned
