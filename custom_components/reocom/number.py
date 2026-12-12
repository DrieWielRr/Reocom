"""The doorbell's volumes."""

from __future__ import annotations

from homeassistant.components.number import NumberEntity
from homeassistant.config_entries import ConfigEntry
from homeassistant.const import PERCENTAGE
from homeassistant.core import HomeAssistant
from homeassistant.helpers.entity_platform import AddConfigEntryEntitiesCallback

from .chime import ReocomChimeEntity, add_chime_entities
from .entity import ReocomEntity

# (capability and key, the library's name for it, the argument that sets it)
VOLUMES = (
    ("volume", "volume", "volume"),
    ("volume_speak", "volume_speak", "volume_speak"),
    ("volume_doorbell", "volume_doorbell", "volume_doorbell"),
)


async def async_setup_entry(hass: HomeAssistant, entry: ConfigEntry, async_add_entities: AddConfigEntryEntitiesCallback) -> None:
    add_chime_entities(entry, async_add_entities, lambda coordinator, dev_id: [ChimeVolume(coordinator, dev_id), ChimeSilent(coordinator, dev_id)])
    coordinator = entry.runtime_data
    if not coordinator.api.is_admin:
        return  # the doorbell only lets an administrator change its settings
    async_add_entities(VolumeNumber(coordinator, key, getter, setter) for key, getter, setter in VOLUMES if coordinator.api.supported(coordinator.channel, key))


class VolumeNumber(ReocomEntity, NumberEntity):
    _attr_native_min_value = 0
    _attr_native_max_value = 100
    _attr_native_step = 1
    _attr_native_unit_of_measurement = PERCENTAGE

    def __init__(self, coordinator, key: str, getter: str, setter: str) -> None:
        super().__init__(coordinator, key)
        self._attr_translation_key = key
        self._getter = getter
        self._setter = setter

    @property
    def native_value(self) -> int | None:
        return getattr(self.coordinator.api, self._getter)(self.coordinator.channel)

    async def async_set_native_value(self, value: float) -> None:
        await self.coordinator.api.set_volume(self.coordinator.channel, **{self._setter: int(value)})
        await self.coordinator.async_request_refresh()


class ChimeVolume(ReocomChimeEntity, NumberEntity):
    _attr_translation_key = "chime_volume"
    _attr_native_min_value = 0
    _attr_native_max_value = 4  # the chime has five levels
    _attr_native_step = 1

    def __init__(self, coordinator, dev_id: int) -> None:
        super().__init__(coordinator, dev_id, "volume")

    @property
    def native_value(self) -> int | None:
        return self.chime.volume

    async def async_set_native_value(self, value: float) -> None:
        await self.chime.set_option(volume=int(value))
        await self.coordinator.async_request_refresh()


class ChimeSilent(ReocomChimeEntity, NumberEntity):
    """Silences the chime for this many minutes from now; 0 ends the silence."""

    _attr_translation_key = "chime_silent"
    _attr_native_min_value = 0
    _attr_native_max_value = 720  # the chime's limit: 12 hours
    _attr_native_step = 1
    _attr_native_unit_of_measurement = "min"

    def __init__(self, coordinator, dev_id: int) -> None:
        super().__init__(coordinator, dev_id, "silent")

    @property
    def native_value(self) -> int | None:
        return round(self.chime.silent_time / 60)

    async def async_set_native_value(self, value: float) -> None:
        await self.chime.set_silent_time(int(value) * 60)
        await self.coordinator.async_request_refresh()
