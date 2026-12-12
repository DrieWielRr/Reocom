"""The sealed package: what Home Assistant sends to a paired phone, and the pairing code.

Format, version 1 (the Android app implements the same):

    package   = "1." + phone_id + "." + base64url(nonce[12] + ciphertext + tag[16])
    cipher    = AES-256-GCM with the phone's key; associated data = "1." + phone_id (ASCII)
    plaintext = UTF-8 JSON
    pairing   = "reocom1:" + phone_id + ":" + base64url(key[32])    (what the QR code holds)

base64url is written without padding. The phone id is not secret: it only tells the app which key to use.
"""

from __future__ import annotations

import base64
import os
import secrets

from cryptography.exceptions import InvalidTag
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

VERSION = "1"
KEY_BYTES = 32
NONCE_BYTES = 12
PAIRING_PREFIX = "reocom1"


class SealError(Exception):
    """The package is not one this key can open."""


def b64e(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode("ascii")


def b64d(text: str) -> bytes:
    return base64.urlsafe_b64decode(text + "=" * (-len(text) % 4))


def new_phone() -> tuple[str, bytes]:
    """A new phone id and a random 256-bit key."""
    return secrets.token_hex(4), os.urandom(KEY_BYTES)


def pairing_code(phone_id: str, key: bytes) -> str:
    return f"{PAIRING_PREFIX}:{phone_id}:{b64e(key)}"


def seal(phone_id: str, key: bytes, plaintext: bytes, nonce: bytes | None = None) -> str:
    nonce = nonce or os.urandom(NONCE_BYTES)
    header = f"{VERSION}.{phone_id}"
    sealed = AESGCM(key).encrypt(nonce, plaintext, header.encode("ascii"))
    return f"{header}.{b64e(nonce + sealed)}"


def package_phone_id(package: str) -> str:
    """The phone id in a package, to find its key."""
    parts = package.split(".")
    if len(parts) != 3 or parts[0] != VERSION:
        raise SealError("not a version 1 package")
    return parts[1]


def open_package(key: bytes, package: str) -> bytes:
    phone_id = package_phone_id(package)
    raw = b64d(package.split(".")[2])
    if len(raw) < NONCE_BYTES + 16:
        raise SealError("package too short")
    try:
        return AESGCM(key).decrypt(raw[:NONCE_BYTES], raw[NONCE_BYTES:], f"{VERSION}.{phone_id}".encode("ascii"))
    except InvalidTag as err:
        raise SealError("wrong key or changed package") from err
