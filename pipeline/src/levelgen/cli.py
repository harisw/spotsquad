"""The levelgen command line. Thin on purpose: it reads options, wires adapters, calls modules.

This is the composition root: the only module that knows which adapters exist.
"""

import json
import subprocess
import uuid
from contextlib import ExitStack
from dataclasses import dataclass
from datetime import UTC, datetime
from enum import StrEnum
from importlib.metadata import version
from pathlib import Path
from typing import Annotated

import typer

from levelgen.adapters.cloudflare import FLUX_SCHNELL, CloudflareImages, cloudflare_client
from levelgen.adapters.http import ApiClient
from levelgen.adapters.local_store import LocalBundleStore
from levelgen.adapters.openrouter import (
    OpenRouterImages,
    OpenRouterVision,
    available_models,
    openrouter_client,
)
from levelgen.adapters.r2_store import R2BundleStore, r2_client
from levelgen.application.bundle import approve as approve_bundle
from levelgen.application.ports import BundleStore, ImageGenerator
from levelgen.application.runner import RunSettings, run_levels
from levelgen.contract import json_schemas
from levelgen.domain.detection import BoxFormat
from levelgen.domain.difficulty import DIFFICULTIES
from levelgen.domain.theme import load_theme
from levelgen.log import configure_logging

app = typer.Typer(no_args_is_help=True, help="Generate hidden-object level bundles.")


class ImageProvider(StrEnum):
    CLOUDFLARE = "cloudflare"
    OPENROUTER = "openrouter"


class BundleStoreKind(StrEnum):
    LOCAL = "local"
    R2 = "r2"


# Secrets come from the environment (.env); the options exist so --help documents them.
OpenRouterKey = Annotated[str, typer.Option(envvar="OPENROUTER_API_KEY", show_default=False)]
CloudflareAccount = Annotated[str, typer.Option(envvar="CLOUDFLARE_ACCOUNT_ID", show_default=False)]
CloudflareToken = Annotated[str, typer.Option(envvar="CLOUDFLARE_API_TOKEN", show_default=False)]
Work = Annotated[Path, typer.Option(help="Where runs are kept (git-ignored).")]
R2AccessKey = Annotated[str, typer.Option(envvar="R2_ACCESS_KEY_ID", show_default=False)]
R2SecretKey = Annotated[str, typer.Option(envvar="R2_SECRET_ACCESS_KEY", show_default=False)]
R2BundlesBucket = Annotated[str, typer.Option(envvar="R2_BUNDLES_BUCKET")]
ApprovedFolder = Annotated[Path, typer.Option(help="The folder, for --bundle-store local.")]


@dataclass(frozen=True, slots=True)
class Keys:
    openrouter: str
    cloudflare_account: str
    cloudflare_token: str


@app.callback()
def _setup(
    log_json: Annotated[
        bool | None,
        typer.Option("--log-json/--log-text", help="Default: JSON unless a person is watching."),
    ] = None,
) -> None:
    configure_logging(json=log_json)


@app.command()
def run(
    openrouter_key: OpenRouterKey,
    vision_model: Annotated[list[str], typer.Option(envvar="LEVELGEN_VISION_MODELS")],
    box_format: Annotated[BoxFormat, typer.Option(envvar="LEVELGEN_BOX_FORMAT")],
    image_provider: Annotated[
        ImageProvider, typer.Option(envvar="LEVELGEN_IMAGE_PROVIDER")
    ] = ImageProvider.CLOUDFLARE,
    image_model: Annotated[str | None, typer.Option(envvar="LEVELGEN_IMAGE_MODEL")] = None,
    cloudflare_account: CloudflareAccount = "",
    cloudflare_token: CloudflareToken = "",
    theme: Path = Path("themes/market.yaml"),
    difficulty: Annotated[
        int, typer.Option(min=min(DIFFICULTIES), max=max(DIFFICULTIES), help="1 is the easiest.")
    ] = 2,
    levels: int = 3,
    seed: int = 1,
    allow_paid: bool = False,
    work: Work = Path("work"),
) -> None:
    """Start a new run. Repeat --vision-model to give fallbacks, best first."""
    if image_model is None:
        if image_provider is not ImageProvider.CLOUDFLARE:
            raise typer.BadParameter("set --image-model for OpenRouter")
        image_model = FLUX_SCHNELL
    settings = RunSettings(
        run_id=str(uuid.uuid7()),
        theme_file=theme,
        difficulty=difficulty,
        levels=levels,
        seed=seed,
        image_provider=image_provider.value,
        image_model=image_model,
        vision_models=tuple(vision_model),
        box_format=box_format,
        allow_paid=allow_paid,
        git_sha=_git_sha(),
        started_at=datetime.now(UTC),
    )
    _execute(settings, Keys(openrouter_key, cloudflare_account, cloudflare_token), work)


@app.command()
def resume(
    run_id: str,
    openrouter_key: OpenRouterKey,
    cloudflare_account: CloudflareAccount = "",
    cloudflare_token: CloudflareToken = "",
    work: Work = Path("work"),
) -> None:
    """Finish a run with its saved settings. Built levels and finished steps are skipped."""
    settings_file = work / run_id / "run.json"
    settings = RunSettings.model_validate_json(settings_file.read_text(encoding="utf-8"))
    _execute(settings, Keys(openrouter_key, cloudflare_account, cloudflare_token), work)


@app.command()
def approve(
    run_id: str,
    level: str,
    bundle_store: BundleStoreKind = BundleStoreKind.LOCAL,
    to: ApprovedFolder = Path("approved"),
    cloudflare_account: CloudflareAccount = "",
    r2_access_key_id: R2AccessKey = "",
    r2_secret_access_key: R2SecretKey = "",
    r2_bundles_bucket: R2BundlesBucket = "",
    work: Work = Path("work"),
) -> None:
    """Check a reviewed bundle and publish it for the importer. The preview stays local."""
    store: BundleStore
    match bundle_store:
        case BundleStoreKind.LOCAL:
            store = LocalBundleStore(to)
        case BundleStoreKind.R2:
            if not (cloudflare_account and r2_access_key_id and r2_secret_access_key):
                raise typer.BadParameter(
                    "set CLOUDFLARE_ACCOUNT_ID, R2_ACCESS_KEY_ID and R2_SECRET_ACCESS_KEY"
                )
            if not r2_bundles_bucket:
                raise typer.BadParameter("set R2_BUNDLES_BUCKET")
            client = r2_client(cloudflare_account, r2_access_key_id, r2_secret_access_key)
            store = R2BundleStore(client, r2_bundles_bucket)
    target = approve_bundle(work / run_id / level / "bundle", store)
    typer.echo(f"approved {target}")


@app.command()
def models(openrouter_key: OpenRouterKey) -> None:
    """List OpenRouter's image models (free and paid) and free vision models right now."""
    with openrouter_client(openrouter_key) as api:
        typer.echo(json.dumps(available_models(api), indent=2))


@app.command()
def schemas(out: Annotated[Path, typer.Argument(file_okay=False)]) -> None:
    """Write the bundle's JSON Schemas (the published contract)."""
    out.mkdir(parents=True, exist_ok=True)
    for name, schema in json_schemas().items():
        (out / f"{name}.schema.json").write_text(
            json.dumps(schema, indent=2, sort_keys=True) + "\n", encoding="utf-8"
        )
    typer.echo(f"wrote {out}")


def _execute(settings: RunSettings, keys: Keys, work: Path) -> None:
    # An ExitStack closes every client opened inside it, however many and whatever goes wrong.
    with ExitStack() as clients:
        openrouter = clients.enter_context(openrouter_client(keys.openrouter))
        detector = OpenRouterVision(
            openrouter, settings.vision_models, settings.box_format, allow_paid=settings.allow_paid
        )
        report = run_levels(
            settings,
            load_theme(settings.theme_file),
            DIFFICULTIES[settings.difficulty],
            _generator(settings, keys, clients, openrouter),
            detector,
            work / settings.run_id,
            generator_name=f"levelgen {version('levelgen')}",
        )
    typer.echo(f"run {settings.run_id}")
    typer.echo(
        f"  built {len(report.built)}, skipped {len(report.skipped)}, "
        f"rejected {len(report.rejected)}, failed {len(report.failed)}"
    )
    if report.stopped_early:
        typer.echo("  stopped: free quota used up for today. Resume tomorrow with:")
        typer.echo(f"  uv run --env-file .env levelgen resume {settings.run_id}")
        # Exit codes are an API: a script or CI job can tell "done" from "come back tomorrow".
        raise typer.Exit(1)


def _generator(
    settings: RunSettings, keys: Keys, clients: ExitStack, openrouter: ApiClient
) -> ImageGenerator:
    match ImageProvider(settings.image_provider):
        case ImageProvider.CLOUDFLARE:
            if not (keys.cloudflare_account and keys.cloudflare_token):
                raise typer.BadParameter("set CLOUDFLARE_ACCOUNT_ID and CLOUDFLARE_API_TOKEN")
            api = clients.enter_context(
                cloudflare_client(keys.cloudflare_account, keys.cloudflare_token)
            )
            return CloudflareImages(api, settings.image_model)
        case ImageProvider.OPENROUTER:
            # The same client as the detector: one account, so one throttle for both.
            return OpenRouterImages(
                openrouter, settings.image_model, allow_paid=settings.allow_paid
            )


def _git_sha() -> str | None:
    try:
        result = subprocess.run(
            ["git", "rev-parse", "HEAD"], capture_output=True, text=True, check=True
        )
    except OSError, subprocess.CalledProcessError:
        return None  # not a checkout, or no git: the run still works, it just can't say which code
    return result.stdout.strip()
