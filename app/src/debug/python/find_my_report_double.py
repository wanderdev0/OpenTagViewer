"""
Location reports as a passing iPhone makes them, for tests that stand in for Apple's server.

Encrypted to the key an invented tag has at that moment, so FindMy.py's real decryption runs on
them. That matters for what is counted as well as for what is read: a tag Apple has a report for
costs one request, and one it has none for costs three, because the search then goes on through the
keys of the last seven days.

Used by the desktop tests of the widget's limits and, through the bridge, by the instrumented ones.
**Debug source set only**, like ``apple_test_double``.
"""

from __future__ import annotations

import base64
import hashlib
import json
from datetime import datetime, timezone

from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.hazmat.primitives.ciphers import Cipher, algorithms, modes
from cryptography.hazmat.primitives.serialization import Encoding, PublicFormat
from findmy import FindMyAccessory
from findmy.keys import KeyPair, KeyPairType

#: Apple counts the seconds in a report from the first day of 2001.
_APPLES_EPOCH = 978_307_200
_CURVE = ec.SECP224R1()


def encrypted(key: KeyPair, when: datetime, latitude: float, longitude: float) -> str:
    """One report to this key, in base64 as Apple hands it out."""
    ephemeral = ec.generate_private_key(_CURVE)
    public = ephemeral.public_key().public_bytes(Encoding.X962, PublicFormat.UncompressedPoint)
    private = ec.derive_private_key(int.from_bytes(key.private_key_bytes, "big"), _CURVE)
    shared = ephemeral.exchange(ec.ECDH(), private.public_key())
    symmetric = hashlib.sha256(shared + b"\0\0\0\1" + public).digest()

    cipher = Cipher(algorithms.AES(symmetric[:16]), modes.GCM(symmetric[16:])).encryptor()
    place = b"".join(int(degrees * 1e7).to_bytes(4, "big", signed=True)
                     for degrees in (latitude, longitude))
    accuracyAndStatus = bytes([10, 0])
    body = cipher.update(place + accuracyAndStatus) + cipher.finalize()

    seconds = int(when.timestamp()) - _APPLES_EPOCH
    confidence = bytes([2])
    return base64.b64encode(
        seconds.to_bytes(4, "big") + confidence + public + body + cipher.tag).decode()


def aReportFor(accessoryJson: str, unixMs: int, latitude: float, longitude: float) -> str:
    """
    What Apple's answer holds about a stored tag that was seen there and then: its key's id, and
    the report. As JSON, for a server on the Java side.

    The moment has to be after the tag's alignment, from where its key is counted on.
    """
    accessory = FindMyAccessory.from_json(json.loads(accessoryJson))
    when = datetime.fromtimestamp(unixMs / 1000, tz=timezone.utc)
    key = next(each for each in accessory.keys_at(accessory.get_max_index(when))
               if each.key_type == KeyPairType.PRIMARY)
    return json.dumps({
        "id": key.hashed_adv_key_b64,
        "locationInfo": [encrypted(key, when, latitude, longitude)],
    })
