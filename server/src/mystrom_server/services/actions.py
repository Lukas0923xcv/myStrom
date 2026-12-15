from __future__ import annotations

from ..errors import AppError, not_found
from .control import ControlService
from .groups import GroupService, SceneService
from .repository import DeviceRepository

VALID_ACTIONS = {
    "device": ("on", "off", "toggle"),
    "group": ("on", "off"),
    "scene": ("activate",),
}


class ActionRunner:
    """Runs one action on a device, group or scene. Used by schedules, timers and rules."""

    def __init__(
        self, repo: DeviceRepository, control: ControlService, groups: GroupService, scenes: SceneService
    ) -> None:
        self.repo = repo
        self.control = control
        self.groups = groups
        self.scenes = scenes

    async def validate(self, target_type: str, target_id: int, action: str) -> None:
        allowed = VALID_ACTIONS.get(target_type, ())
        if action not in allowed:
            raise AppError(
                422, "invalid_action", f"action {action!r} is not valid for a {target_type}",
                {"allowed": list(allowed)},
            )
        if target_type == "device":
            if await self.repo.get(target_id) is None:
                raise AppError(422, "unknown_target", f"device {target_id} does not exist")
        elif target_type == "group":
            try:
                await self.groups.get(target_id)
            except AppError:
                raise AppError(422, "unknown_target", f"group {target_id} does not exist") from None
        else:
            try:
                await self.scenes.get(target_id)
            except AppError:
                raise AppError(422, "unknown_target", f"scene {target_id} does not exist") from None

    async def run(self, target_type: str, target_id: int, action: str, source: str) -> str | None:
        """Returns None on success, otherwise an error code."""
        try:
            if target_type == "device":
                await self.control.switch(target_id, action, source)  # type: ignore[arg-type]
                return None
            if target_type == "group":
                result = await self.groups.switch(target_id, action == "on", source)
            elif target_type == "scene":
                result = await self.scenes.activate(target_id, source)
            else:
                raise not_found(target_type, target_id)
        except AppError as e:
            return e.code
        failed = [r for r in result.results if not r.ok]
        return failed[0].error_code if failed else None
