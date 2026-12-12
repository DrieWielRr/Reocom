"""Choose a recorded reply to play at the door."""

from __future__ import annotations

from homeassistant.components.select import SelectEntity
from homeassistant.config_entries import ConfigEntry
from homeassistant.core import HomeAssistant
from homeassistant.helpers.entity_platform import AddConfigEntryEntitiesCallback

from .chime import OFF, TONES, ReocomChimeEntity, add_chime_entities, event_name
from .entity import ReocomEntity
from reolink_aio.enums import ChimeToneEnum


async def async_setup_entry(hass: HomeAssistant, entry: ConfigEntry, async_add_entities: AddConfigEntryEntitiesCallback) -> None:
    def chime_selects(coordinator, dev_id: int) -> list:
        chime = coordinator.api.chime(dev_id)
        return [ChimePlay(coordinator, dev_id)] + [ChimeTone(coordinator, dev_id, event) for event in (chime.chime_event_types if chime else [])]

    add_chime_entities(entry, async_add_entities, chime_selects)
    coordinator = entry.runtime_data
    # Playing a reply needs an administrator on the doorbell (tried with a normal user: refused).
    if coordinator.api.is_admin and coordinator.api.supported(coordinator.channel, "play_quick_reply"):
        async_add_entities([ReplySelect(coordinator)])


class ReplySelect(ReocomEntity, SelectEntity):
    """Picking a reply plays it. The entity has no state of its own, so any reply can be picked again."""

    _attr_translation_key = "reply"

    def __init__(self, coordinator) -> None:
        super().__init__(coordinator, "reply")

    def _replies(self) -> dict[str, int]:
        """Reply name to file id, without the doorbell's "off" entry; a repeated name gets its id."""
        replies: dict[str, int] = {}
        for file_id, name in self.coordinator.api.quick_reply_dict(self.coordinator.channel).items():
            if file_id >= 0:
                replies[name if name not in replies else f"{name} ({file_id})"] = file_id
        return replies

    @property
    def options(self) -> list[str]:
        return list(self._replies())

    @property
    def current_option(self) -> str | None:
        return None

    async def async_select_option(self, option: str) -> None:
        await self.coordinator.api.play_quick_reply(self.coordinator.channel, self._replies()[option])


class ChimeTone(ReocomChimeEntity, SelectEntity):
    """The melody the chime plays for one kind of event, or off."""

    _attr_translation_key = "chime_tone"
    _attr_options = [OFF, *TONES]

    def __init__(self, coordinator, dev_id: int, event_type: str) -> None:
        super().__init__(coordinator, dev_id, f"tone_{event_type}")
        self._event = event_type
        self._attr_translation_placeholders = {"event": event_name(event_type)}

    @property
    def current_option(self) -> str | None:
        chime = self.chime
        name = chime.tone_name(self._event) if chime else None
        return OFF if name == "off" else name

    async def async_select_option(self, option: str) -> None:
        await self.chime.set_tone(self._event, -1 if option == OFF else ChimeToneEnum[option].value)
        await self.coordinator.async_request_refresh()


class ChimePlay(ReocomChimeEntity, SelectEntity):
    """Picking a melody plays it on the chime. No state of its own, so the same one can be picked again."""

    _attr_translation_key = "chime_play"
    _attr_options = TONES

    def __init__(self, coordinator, dev_id: int) -> None:
        super().__init__(coordinator, dev_id, "play")

    @property
    def current_option(self) -> str | None:
        return None

    async def async_select_option(self, option: str) -> None:
        await self.chime.play(ChimeToneEnum[option].value)
