"""
The certificate authorities this app's Python trusts, in place of the list Chaquopy ships.

**Chaquopy decides this by default, and its answer is frozen.** At startup it replaces
`ssl.SSLContext.set_default_verify_paths`, so that every context loads a `cacert.pem` bundled with
Chaquopy itself (`initialize_ssl` in its `java/android/__init__.py`). That copy only changes when the
app moves to a newer Chaquopy, and 16.1.0's dates from May 2025.

**In October 2026 that stopped being harmless.** The private keys of eight eMudhra intermediate CAs
turned out to be computable from their public certificates (GHSA-6q48-6c7w-9gw2 / CVE-2026-144304).
Chaquopy 16.1.0's list still trusts the root the six TLS ones chain to and the root that cross-signed
all eight, Python 3.12.7 has no denylist for them, nothing here checks revocation, and FindMy.py adds
Apple's root to the platform list rather than pinning. So a forged certificate would have been
accepted from anybody on the network path: for `gsa.apple.com`, which is sent the 2FA code, and for
`setup.icloud.com`, which is sent the Apple ID and the PET and answers with the iCloud tokens.

So the list comes from `certifi` instead, pinned like every other Python dependency (AGENTS.md
rules 14 and 25), and :data:`DISTRUSTED_ROOTS` are left out of whatever list a context loads by
default. A context given a list of its own, with `cafile=` or `load_verify_locations`, is not
filtered; nothing in the app does that with a full CA list.

**Importing this module is what installs it, and only on Android** - nowhere else has Chaquopy
replaced the platform's own store. It has to be imported before aiohttp, which builds its default
contexts at import time; one built earlier keeps the old list. `main.py` imports it first for that
reason.
"""

from __future__ import annotations

import base64
import hashlib
import re
import ssl
import sys
from collections.abc import Callable

DISTRUSTED_ROOTS: dict[str, str] = {
    "86a1ecba089c4a8d3bbe2734c612ba341d813e043cf9e8a862cd5c57a36bbe6b":
        "emSign ECC Root CA - G3, which cross-signs emSign Root TLS CA - G3, the issuer of the six "
        "compromised TLS intermediates",
    "d7a7a0fb5d7e2731d771e9484ebcdef71d5f0c3e0a2948782bc83ee0ea699ef4":
        "AAA Certificate Services, which cross-signed all eight compromised intermediates",
}
"""
Roots left out of whatever list a context loads by default, by the SHA-256 of their DER encoding.

**Both are needed.** Removing the eMudhra root alone still lets the Sectigo cross-signed copies of
the same intermediates verify through AAA Certificate Services. Neither is in certifi 2026.11.20;
this is what keeps an older list - Chaquopy's, if certifi cannot be used - from trusting them.

The eight were issued by emSign Root TLS CA - G3 (six) and emSign Root CS CA - G3 (two, for code
signing). Those two are not refused here because neither Chaquopy 16.1.0's list nor certifi
2026.11.20 carries them.
"""

_PEM = re.compile(r"-----BEGIN CERTIFICATE-----(.+?)-----END CERTIFICATE-----", re.S)


def fingerprint(der: bytes) -> str:
    """The SHA-256 of a certificate's DER encoding, as lower-case hex."""
    return hashlib.sha256(der).hexdigest()


def certificates_in(pem_bundle: str) -> list[bytes]:
    """Every certificate in a PEM bundle, as DER, in order."""
    return [base64.b64decode("".join(body.split())) for body in _PEM.findall(pem_bundle)]


def without_distrusted(certificates: list[bytes]) -> list[bytes]:
    """The same certificates, less any in :data:`DISTRUSTED_ROOTS`."""
    return [der for der in certificates if fingerprint(der) not in DISTRUSTED_ROOTS]


def _certifis_roots() -> list[bytes]:
    import certifi
    return certificates_in(certifi.contents())


def _platforms_roots() -> list[bytes]:
    """The roots a fresh context loads by default, as things stand."""
    probe = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
    probe.set_default_verify_paths()
    return probe.get_ca_certs(binary_form=True)


def install() -> int:
    """
    Make every new `ssl` context trust certifi's list by default, less :data:`DISTRUSTED_ROOTS`.

    **Falls back to the platform's list rather than failing** when certifi is missing, unreadable,
    empty or damaged: that is a packaging fault, and it should cost the newer list rather than every
    sign-in. The refused roots are taken out of the fallback too, which is the half that matters.

    :return: how many roots are now trusted. Nothing is changed when neither list can be used.
    """
    sources: list[tuple[str, Callable[[], list[bytes]]]] = [
        ("certifi", _certifis_roots),
        ("the platform's own list", _platforms_roots),
    ]
    for source, read in sources:
        try:
            roots = without_distrusted(read())
            cadata = b"".join(roots)
            # Into a throwaway context first. OpenSSL refuses an empty list or a damaged certificate
            # here; once installed, the same list would make every new context raise.
            ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT).load_verify_locations(cadata=cadata)
        except Exception as error:
            # Whatever it was. This runs while main.py is being imported, so an exception here would
            # take every Python feature in the app with it.
            print(f"trust_store: cannot use {source}: {error!r}")
            continue

        def set_default_verify_paths(context: ssl.SSLContext) -> None:
            context.load_verify_locations(cadata=cadata)

        # setattr, because that is what Chaquopy does to the same attribute, and pyright rightly
        # objects to assigning over a method by name.
        setattr(ssl.SSLContext, "set_default_verify_paths", set_default_verify_paths)
        print(f"trust_store: Python trusts {len(roots)} root certificates, from {source}")
        return len(roots)

    print("trust_store: no usable CA list; leaving things as they were")
    return 0


def install_on_android() -> bool:
    """Install, when this is Chaquopy's Python. Anywhere else the platform's store is left alone."""
    if not hasattr(sys, "getandroidapilevel"):
        return False
    install()
    return True


install_on_android()
