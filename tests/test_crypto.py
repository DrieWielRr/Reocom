"""The sealed package format, with fixed vectors that the Android app's tests use too."""

import pytest

from custom_components.reocom.crypto import SealError, b64d, open_package, package_phone_id, pairing_code, seal

# Fixed values, so the Python and Android implementations can be checked against each other.
KEY = bytes(range(32))
NONCE = bytes(range(100, 112))
PHONE = "a1b2c3d4"
PLAINTEXT = b'{"v":1,"name":"Front door"}'
VECTOR = "1.a1b2c3d4.ZGVmZ2hpamtsbW5vMzmoREPYerxQAzKN-F9IuzCtaH6rCJwd1fPR_RS2aD9gRgR84-LMqd7cEQ"


def test_round_trip_and_fixed_vector() -> None:
    package = seal(PHONE, KEY, PLAINTEXT, NONCE)
    assert package == VECTOR  # the Android tests hold the same string
    assert open_package(KEY, package) == PLAINTEXT
    assert package_phone_id(package) == PHONE
    assert b64d(package.split(".")[2])[:12] == NONCE


def test_a_new_nonce_each_time() -> None:
    assert seal(PHONE, KEY, PLAINTEXT) != seal(PHONE, KEY, PLAINTEXT)


@pytest.mark.parametrize("damage", ["flip", "other_phone", "other_key", "short", "version"])
def test_what_cannot_be_opened(damage: str) -> None:
    package = seal(PHONE, KEY, PLAINTEXT, NONCE)
    key = KEY
    if damage == "flip":
        head, _, body = package.rpartition(".")
        package = f"{head}.{body[:5]}{'B' if body[5] != 'B' else 'C'}{body[6:]}"
    elif damage == "other_phone":
        package = package.replace(PHONE, "ffffffff", 1)  # the header is authenticated
    elif damage == "other_key":
        key = bytes(32)
    elif damage == "short":
        package = f"1.{PHONE}.AAAA"
    elif damage == "version":
        package = "2." + package[2:]
    with pytest.raises(SealError):
        open_package(key, package)


def test_pairing_code_shape() -> None:
    code = pairing_code(PHONE, KEY)
    prefix, phone, key = code.split(":")
    assert (prefix, phone) == ("reocom1", PHONE) and b64d(key) == KEY
