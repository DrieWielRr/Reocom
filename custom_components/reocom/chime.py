"""The chimes paired with the doorbell: their own devices, with volume, light, tones and a silent timer."""

from __future__ import annotations

from collections.abc import Callable

from homeassistant.config_entries import ConfigEntry
from homeassistant.core import HomeAssistant, callback
from homeassistant.helpers import device_registry as dr
from homeassistant.helpers.device_registry import DeviceInfo
from homeassistant.helpers.entity import Entity
from homeassistant.helpers.entity_platform import AddConfigEntryEntitiesCallback
from homeassistant.helpers.update_coordinator import CoordinatorEntity
from reolink_aio.enums import ChimeToneEnum

from .const import CONF_NAME, DOMAIN
from .coordinator import ReocomCoordinator

TONES = [tone.name for tone in ChimeToneEnum if tone.value >= 0]  # the melodies, without "off"
OFF = "off"

EVENT_NAMES = {"visitor": "Visitor", "md": "Motion", "other": "Motion", "people": "Person", "vehicle": "Vehicle", "pet": "Pet", "dog_cat": "Animal", "face": "Face"}


def event_name(event_type: str) -> str:
    return EVENT_NAMES.get(event_type, event_type.replace("_", " ").capitalize())


def add_chime_entities(entry: ConfigEntry, async_add_entities: AddConfigEntryEntitiesCallback, make: Callable[[ReocomCoordinator, int], list[Entity]]) -> None:
    """Adds the entities `make(coordinator, chime id)` gives for every chime, now and whenever a new one turns up."""
    coordinator: ReocomCoordinator = entry.runtime_data
    if not coordinator.api.is_admin:
        return  # the doorbell only lets an administrator change its settings
    known: set[str] = set()

    @callback
    def discover() -> None:
        # Asked at every reading: a chime, or one of its event types, can turn up after the first one.
        fresh = []
        for chime in coordinator.api.chime_list:
            _register_device(coordinator, chime)
            for entity in make(coordinator, chime.dev_id):
                if entity.unique_id not in known:
                    known.add(entity.unique_id)
                    fresh.append(entity)
        if fresh:
            async_add_entities(fresh)

    discover()
    entry.async_on_unload(coordinator.async_add_listener(discover))


def _register_device(coordinator: ReocomCoordinator, chime) -> None:
    """The chime's device, linked to the doorbell's (`via_device_id`: the name-based link is deprecated)."""
    registry = dr.async_get(coordinator.hass)
    entry = coordinator.config_entry
    parent = registry.async_get_or_create(config_entry_id=entry.entry_id, identifiers={(DOMAIN, entry.entry_id)}, name=entry.data[CONF_NAME])
    registry.async_get_or_create(
        config_entry_id=entry.entry_id,
        identifiers={(DOMAIN, f"{entry.entry_id}_chime_{chime.dev_id}")},
        name=chime.name,
        manufacturer="Reolink",
        model="Reolink Chime",
        sw_version=chime.sw_version,
        via_device_id=parent.id,
    )


class ReocomChimeEntity(CoordinatorEntity[ReocomCoordinator]):
    """An entity of one chime. The chime is looked up each time: the library replaces its objects when it reads."""

    _attr_has_entity_name = True

    def __init__(self, coordinator: ReocomCoordinator, dev_id: int, key: str) -> None:
        super().__init__(coordinator)
        self._dev_id = dev_id
        entry = coordinator.config_entry
        self._attr_unique_id = f"{entry.entry_id}_chime_{dev_id}_{key}"
        self._attr_device_info = DeviceInfo(identifiers={(DOMAIN, f"{entry.entry_id}_chime_{dev_id}")})  # the device itself is made by _register_device

    @property
    def chime(self):
        return self.coordinator.api.chime(self._dev_id)

    @property
    def available(self) -> bool:
        chime = self.chime
        return super().available and chime is not None and chime.online
