"""Visitor, and one sensor for each kind of alarm the doorbell has sent."""

from __future__ import annotations

from homeassistant.components.binary_sensor import BinarySensorDeviceClass, BinarySensorEntity
from homeassistant.config_entries import ConfigEntry
from homeassistant.core import HomeAssistant
from homeassistant.helpers import entity_registry as er
from homeassistant.helpers.entity_platform import AddConfigEntryEntitiesCallback

from .common import alarm_name
from .const import RING_EVENTS
from .entity import ReocomEntity

PREFIX = "alarm_"


async def async_setup_entry(hass: HomeAssistant, entry: ConfigEntry, async_add_entities: AddConfigEntryEntitiesCallback) -> None:
    coordinator = entry.runtime_data
    async_add_entities([VisitorSensor(coordinator)])

    # Sensors from earlier alarms come back with the integration, before the next one arrives.
    known: set[str] = set()
    registry = er.async_get(hass)
    restored = []
    for reg in er.async_entries_for_config_entry(registry, entry.entry_id):
        key = reg.unique_id.removeprefix(f"{entry.entry_id}_")
        if reg.domain == "binary_sensor" and key.startswith(PREFIX):
            kind = key.removeprefix(PREFIX).upper()
            known.add(kind)
            restored.append(AlarmSensor(coordinator, kind, reg.original_name or kind.title()))
    async_add_entities(restored)

    def new_alarm(alarm: dict) -> None:
        kind = str(alarm["type"]).upper()
        if kind in RING_EVENTS or kind in known:
            return
        known.add(kind)
        async_add_entities([AlarmSensor(coordinator, kind, alarm_name(alarm))])

    coordinator.new_alarm_listeners.append(new_alarm)
    entry.async_on_unload(lambda: coordinator.new_alarm_listeners.remove(new_alarm))


class _PushSensor(ReocomEntity, BinarySensorEntity):
    """Driven by the doorbell's pushes, so it does not depend on the last read succeeding."""

    @property
    def available(self) -> bool:
        return True


class VisitorSensor(_PushSensor):
    """On for a few seconds after someone pressed the button."""

    _attr_translation_key = "visitor"
    _attr_device_class = BinarySensorDeviceClass.OCCUPANCY

    def __init__(self, coordinator) -> None:
        super().__init__(coordinator, "visitor")

    @property
    def is_on(self) -> bool:
        return "VISITOR" in self.coordinator.active


class AlarmSensor(_PushSensor):
    """On for a few seconds after the doorbell reports this kind of alarm (motion, vehicle, ...).

    The sensor exists once the doorbell has sent the alarm, which it only does when that
    detection is switched on in its push settings. It is named after the doorbell's message.
    """

    _attr_device_class = BinarySensorDeviceClass.MOTION

    def __init__(self, coordinator, kind: str, name: str) -> None:
        super().__init__(coordinator, f"{PREFIX}{kind.lower()}")
        self._kind = kind
        self._attr_name = name

    @property
    def is_on(self) -> bool:
        return self._kind in self.coordinator.active

    @property
    def extra_state_attributes(self) -> dict[str, str]:
        return {"alarm_type": self._kind, "message": self.coordinator.messages.get(self._kind, "")}
