"""The BundleStore port as a local folder: for tests, offline work and a quick look."""

import shutil
from pathlib import Path

from levelgen.application.ports import BUNDLE_FILES


class LocalBundleStore:
    def __init__(self, root: Path) -> None:
        self._root = root

    def publish(self, level: str, folder: Path) -> str:
        target = self._root / level
        if target.exists():
            shutil.rmtree(target)  # a re-approved level replaces the old one completely
        target.mkdir(parents=True)
        for name in BUNDLE_FILES:
            shutil.copy2(folder / name, target / name)
        return str(target)
