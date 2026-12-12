"""The chimes' lights."""

from __future__ import annotations

from homeassistant.components.switch import SwitchEntity
from homeassistant.config_entries import ConfigEntry
from homeassistant.core import HomeAssistant
from homeassistant.helpers.entity_platform import AddConfigEntryEntitiesCallback

from .chime import ReocomChimeEntity, add_chime_entities


async def async_setup_entry(hass: HomeAssistant, entry: ConfigEntry, async_add_entities: AddConfigEntryEntitiesCallback) -> None:
    add_chime_entities(entry, async_add_entities, lambda coordinator, dev_id: [ChimeLed(coordinator, dev_id)])


class ChimeLed(ReocomChimeEntity, SwitchEntity):
    _attr_translation_key = "chime_led"

    def __init__(self, coordinator, dev_id: int) -> None:
        super().__init__(coordinator, dev_id, "led")

    @property
    def is_on(self) -> bool | None:
        return self.chime.led_state

    async def async_turn_on(self, **kwargs) -> None:
        await self.chime.set_option(led=True)
        await self.coordinator.async_request_refresh()

    async def async_turn_off(self, **kwargs) -> None:
        await self.chime.set_option(led=False)
        await self.coordinator.async_request_refresh()
