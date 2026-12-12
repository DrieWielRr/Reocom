"""What every Reocom entity has in common: the doorbell it belongs to."""

from __future__ import annotations

from homeassistant.helpers.device_registry import DeviceInfo
from homeassistant.helpers.update_coordinator import CoordinatorEntity

from .const import CONF_HOST, CONF_NAME, DOMAIN
from .coordinator import ReocomCoordinator


class ReocomEntity(CoordinatorEntity[ReocomCoordinator]):
    _attr_has_entity_name = True

    def __init__(self, coordinator: ReocomCoordinator, key: str) -> None:
        super().__init__(coordinator)
        entry = coordinator.config_entry
        self._attr_unique_id = f"{entry.entry_id}_{key}"
        self._attr_device_info = DeviceInfo(
            identifiers={(DOMAIN, entry.entry_id)},
            name=entry.data[CONF_NAME],
            manufacturer="Reolink",
            model=coordinator.api.model,
            sw_version=coordinator.api.sw_version,
            configuration_url=f"http://{entry.data[CONF_HOST]}",
        )
