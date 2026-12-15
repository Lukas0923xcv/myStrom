import importlib.util
from pathlib import Path

SCRIPT = Path(__file__).resolve().parent.parent / "scripts" / "export_openapi.py"


def _load():
    spec = importlib.util.spec_from_file_location("export_openapi", SCRIPT)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def test_committed_spec_is_current():
    mod = _load()
    assert mod.TARGET.read_text("utf-8") == mod.render(), (
        "server/openapi.json is out of date; run: python scripts/export_openapi.py"
    )


def test_spec_declares_bearer_auth_and_operation_ids():
    import json

    spec = json.loads(_load().render())
    assert spec["components"]["securitySchemes"]["HTTPBearer"]["scheme"] == "bearer"
    for path, ops in spec["paths"].items():
        for method, op in ops.items():
            assert op.get("operationId"), f"{method} {path} has no operationId"
            if path != "/healthz":
                assert op.get("security"), f"{method} {path} is not marked as authenticated"
