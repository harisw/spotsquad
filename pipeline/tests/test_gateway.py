from contextlib import ExitStack

import pytest
from pydantic import ValidationError

from levelgen.gateway import ConfigError, Keys, ModelList, load_models, open_models
from tests.conftest import PIPELINE

KEYS = Keys(openrouter="key", cloudflare_account="account", cloudflare_token="token")
EYES = {"provider": "openrouter", "model": "a/eyes:free", "free": True, "box_format": "xyxy-1000"}
PAID = {"provider": "openrouter", "model": "a/painter", "free": False}
FREE = {"provider": "openrouter", "model": "a/painter:free", "free": True}


def test_the_committed_list_works_without_paid_models() -> None:
    with ExitStack() as clients:
        open_models(load_models(PIPELINE / "models.yaml"), KEYS, clients, allow_paid=False)


def test_paid_models_are_skipped_unless_allowed() -> None:
    models = ModelList.model_validate({"image": [PAID], "vision": [EYES]})
    with ExitStack() as clients:
        with pytest.raises(ConfigError, match="free image model"):
            open_models(models, KEYS, clients, allow_paid=False)
        open_models(models, KEYS, clients, allow_paid=True)


def test_cloudflare_keys_are_only_needed_by_a_list_that_uses_cloudflare() -> None:
    models = ModelList.model_validate({"image": [FREE], "vision": [EYES]})
    with ExitStack() as clients:
        open_models(models, Keys("key", "", ""), clients, allow_paid=False)


@pytest.mark.parametrize(
    "broken",
    [
        {"image": [], "vision": [EYES]},
        {"image": [PAID | {"free": True}], "vision": [EYES]},  # not free, whatever the file says
        {"image": [FREE], "vision": [EYES | {"box_format": "corners"}]},
        {"image": [FREE], "vision": [{k: v for k, v in EYES.items() if k != "box_format"}]},
    ],
)
def test_a_broken_list_is_refused_at_startup(broken: dict[str, object]) -> None:
    with pytest.raises(ValidationError):
        ModelList.model_validate(broken)
