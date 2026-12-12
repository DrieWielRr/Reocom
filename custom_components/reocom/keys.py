"""The paired phones and their keys, kept in Home Assistant's own storage (not in a config entry)."""

from __future__ import annotations

from homeassistant.core import HomeAssistant
from homeassistant.helpers.storage import Store

from .const import DOMAIN
from .crypto import b64d, b64e, new_phone

STORAGE_VERSION = 1


class PhoneKeys:
    """Notify service name -> phone id and key."""

    def __init__(self, hass: HomeAssistant) -> None:
        self._store: Store[dict] = Store(hass, STORAGE_VERSION, f"{DOMAIN}.keys")
        self._phones: dict[str, dict[str, str]] = {}

    async def async_load(self) -> None:
        self._phones = await self._store.async_load() or {}

    def get(self, service: str) -> tuple[str, bytes] | None:
        phone = self._phones.get(service)
        return (phone["id"], b64d(phone["key"])) if phone else None

    def find(self, phone_id: str) -> tuple[str, bytes] | None:
        """The notify service and the key of the phone with this id, from the header of a message."""
        for service, phone in self._phones.items():
            if phone["id"] == phone_id:
                return service, b64d(phone["key"])
        return None

    def paired(self) -> set[str]:
        return set(self._phones)

    async def async_pair(self, service: str) -> tuple[str, bytes]:
        """A new key for this phone; pairing again replaces the old one."""
        phone_id, key = new_phone()
        self._phones[service] = {"id": phone_id, "key": b64e(key)}
        await self._store.async_save(self._phones)
        return phone_id, key

    async def async_forget(self, service: str) -> None:
        if self._phones.pop(service, None) is not None:
            await self._store.async_save(self._phones)
