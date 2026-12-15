"""The levelgen command line. Thin on purpose: it parses options and calls the modules."""

import json
from pathlib import Path
from typing import Annotated

import typer

from levelgen.contract import json_schemas

app = typer.Typer(no_args_is_help=True, help="Generate hidden-object level bundles.")


@app.callback()
def _main() -> None:
    """With a callback, Typer keeps subcommands even while there's only one."""


@app.command()
def schemas(out: Annotated[Path, typer.Argument(file_okay=False)]) -> None:
    """Write the bundle's JSON Schemas (the published contract)."""
    out.mkdir(parents=True, exist_ok=True)
    for name, schema in json_schemas().items():
        (out / f"{name}.schema.json").write_text(
            json.dumps(schema, indent=2, sort_keys=True) + "\n", encoding="utf-8"
        )
    typer.echo(f"wrote {out}")
