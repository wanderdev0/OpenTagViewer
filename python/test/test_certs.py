"""
Tests for `exporter.certs`, which fills the CA gap a frozen build has on a bare system.

The behaviour that matters is when it acts and when it keeps its hands off: a user's own
`SSL_CERT_FILE` and a machine with a working store must both be left exactly as they were, or a
fix for #206 becomes a regression for everyone the bug never touched.
"""

from __future__ import annotations

import ssl
from pathlib import Path

import pytest

from exporter import certs


@pytest.fixture(autouse=True)
def _clean_env(monkeypatch):
    monkeypatch.delenv("SSL_CERT_FILE", raising=False)


def _no_default(monkeypatch):
    """Pretend OpenSSL's compiled default file does not exist -- the frozen-build case."""
    paths = ssl.DefaultVerifyPaths("/nonexistent/cert.pem", "", "", "/nonexistent", "", "")
    monkeypatch.setattr(ssl, "get_default_verify_paths", lambda: paths)


def _has_default(monkeypatch, tmp_path):
    """A present default file -- a machine with an OpenSSL CA file, which Windows normally lacks."""
    real = tmp_path / "ca-certificates.crt"
    real.write_text("-----BEGIN CERTIFICATE-----\n")
    paths = ssl.DefaultVerifyPaths(str(real), str(real), "", "/etc/ssl/certs", "", "")
    monkeypatch.setattr(ssl, "get_default_verify_paths", lambda: paths)


def test_a_users_own_setting_is_left_untouched(monkeypatch):
    _no_default(monkeypatch)
    monkeypatch.setenv("SSL_CERT_FILE", "/home/someone/corporate-ca.pem")

    certs.ensure_ca_bundle()

    import os

    assert os.environ["SSL_CERT_FILE"] == "/home/someone/corporate-ca.pem"


def test_a_working_system_store_is_left_alone(monkeypatch, tmp_path):
    _has_default(monkeypatch, tmp_path)

    certs.ensure_ca_bundle()

    import os

    assert "SSL_CERT_FILE" not in os.environ, "must not override a machine that already verifies"


def test_certifi_fills_the_gap_when_nothing_else_will(monkeypatch):
    _no_default(monkeypatch)

    certs.ensure_ca_bundle()

    import os

    bundle = os.environ.get("SSL_CERT_FILE")
    assert bundle is not None, "a bare frozen build must be given a bundle"
    assert Path(bundle).is_file()
    import certifi

    assert bundle == certifi.where()


def test_nothing_is_set_when_certifi_is_absent(monkeypatch):
    _no_default(monkeypatch)
    import builtins

    real_import = builtins.__import__

    def deny_certifi(name, *args, **kwargs):
        if name == "certifi":
            raise ImportError("no certifi")
        return real_import(name, *args, **kwargs)

    monkeypatch.setattr(builtins, "__import__", deny_certifi)

    certs.ensure_ca_bundle()

    import os

    assert "SSL_CERT_FILE" not in os.environ


# SHA-256 of each root's DER encoding. The same two the app refuses in
# app/src/main/python/trust_store.py, which this package cannot import.
_COMPROMISED_EMUDHRA_ROOTS = {
    # emSign ECC Root CA - G3. It cross-signs emSign Root TLS CA - G3, which issued six of the eight
    # eMudhra intermediates whose keys are public. emSign Root CS CA - G3 issued the other two.
    "86a1ecba089c4a8d3bbe2734c612ba341d813e043cf9e8a862cd5c57a36bbe6b",
    # AAA Certificate Services, which cross-signed all eight.
    "d7a7a0fb5d7e2731d771e9484ebcdef71d5f0c3e0a2948782bc83ee0ea699ef4",
}


def test_the_bundle_it_falls_back_to_does_not_trust_the_emudhra_roots():
    """
    The bundle `ensure_ca_bundle` hands OpenSSL must not carry the roots behind the eMudhra key
    compromise (GHSA-6q48-6c7w-9gw2 / CVE-2026-144304).

    On Windows that bundle is used on every run, so a certifi from before the incident - 2026.7.22
    is what uv.lock held - left every exporter sign-in interceptable. Fails if it is moved back.

    This covers the bundle only. Python on Windows also loads the system's ROOT store, which can hold
    both roots; there it is the interpreter's own denylist that refuses the compromised intermediates,
    and the build workflows check the interpreter has it.
    """
    import base64
    import hashlib
    import re

    import certifi

    bodies = re.findall(
        r"-----BEGIN CERTIFICATE-----(.+?)-----END CERTIFICATE-----", certifi.contents(), re.S)
    carried = {hashlib.sha256(base64.b64decode("".join(body.split()))).hexdigest()
               for body in bodies}

    assert len(carried) > 100, "certifi's bundle did not parse, so this checks nothing"
    assert not _COMPROMISED_EMUDHRA_ROOTS & carried
