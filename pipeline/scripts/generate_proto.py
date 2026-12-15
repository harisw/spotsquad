"""Generates the gRPC code from contracts/ into src/levelgen/pb (git-ignored).

Run it after `uv sync`, and again when the contract changes:  uv run scripts/generate_proto.py
"""

import sys
from importlib.resources import files
from pathlib import Path

from grpc_tools import protoc

PIPELINE = Path(__file__).resolve().parents[1]
CONTRACT = PIPELINE.parent / "contracts" / "pipeline" / "v1"
PACKAGE = "levelgen/pb"


def main() -> int:
    source = PIPELINE / "src"
    target = source / PACKAGE
    target.mkdir(exist_ok=True)
    (target / "__init__.py").write_text('"""Generated from contracts/pipeline/v1."""\n')
    return protoc.main(
        [
            "protoc",
            # Mounts the contract at our package's path, so the generated imports say levelgen.pb.
            f"-I{PACKAGE}={CONTRACT}",
            f"-I{files('grpc_tools') / '_proto'}",
            f"--python_out={source}",
            f"--pyi_out={source}",
            f"--grpc_python_out={source}",
            f"{PACKAGE}/pipeline.proto",
        ]
    )


if __name__ == "__main__":
    sys.exit(main())
