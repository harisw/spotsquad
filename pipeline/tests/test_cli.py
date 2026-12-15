import re
import shutil
from pathlib import Path

from typer.testing import CliRunner

from levelgen.cli import app
from tests.conftest import CONTRACTS

runner = CliRunner()


def test_approve_copies_the_three_importable_files(tmp_path: Path) -> None:
    bundle = tmp_path / "work" / "run-1" / "city-market" / "bundle"
    shutil.copytree(CONTRACTS / "fixtures" / "city-market", bundle)
    (bundle / "preview.png").write_bytes(b"for the reviewer only")

    result = runner.invoke(
        app,
        [
            "--log-json",
            "approve",
            "run-1",
            "city-market",
            "--work",
            str(tmp_path / "work"),
            "--to",
            str(tmp_path / "approved"),
        ],
    )

    assert result.exit_code == 0, result.output
    copied = sorted(p.name for p in (tmp_path / "approved" / "city-market").iterdir())
    assert copied == ["answer.json", "manifest.json", "scene.png"]


def test_openrouter_images_need_a_model_before_anything_is_called() -> None:
    result = runner.invoke(
        app,
        [
            "run",
            "--openrouter-key",
            "unused",
            "--vision-model",
            "some/model:free",
            "--box-format",
            "xyxy-1000",
            "--image-provider",
            "openrouter",
        ],
        env={"LEVELGEN_IMAGE_MODEL": ""},
    )

    assert result.exit_code == 2
    # Typer colours its errors on GitHub Actions, and the codes would split the message.
    plain = re.sub(r"\x1b\[[0-9;]*m", "", result.output)
    assert "set --image-model for OpenRouter" in plain
