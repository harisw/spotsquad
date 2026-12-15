import shutil
from pathlib import Path

import pytest

from levelgen.adapters.local_store import LocalBundleStore
from levelgen.application.bundle import UNITS, approve, to_region
from levelgen.application.ports import BUNDLE_FILES
from levelgen.contract import BundleError, Shape
from levelgen.domain.geometry import Box
from tests.conftest import CONTRACTS


def test_regions_round_outwards_so_they_cover_the_whole_object() -> None:
    box = Box(0.12344, 0.5, 0.20001, 0.6)
    region = to_region(box, Shape.RECT)
    assert region.x <= box.left and region.x + region.w >= box.right
    assert region.x * UNITS == int(region.x * UNITS)  # whole units: 4 decimals


def test_a_box_touching_the_edge_stays_inside_the_image() -> None:
    region = to_region(Box(0.99991, 0.99991, 1.0, 1.0), Shape.ELLIPSE)
    assert region.x + region.w <= 1 and region.y + region.h <= 1


def test_approve_publishes_a_checked_bundle_without_its_preview(tmp_path: Path) -> None:
    bundle = _fixture_bundle(tmp_path)

    where = approve(bundle, LocalBundleStore(tmp_path / "approved"))

    assert where == str(tmp_path / "approved" / "city-market")
    assert sorted(p.name for p in Path(where).iterdir()) == sorted(BUNDLE_FILES)


def test_approve_refuses_a_bundle_that_breaks_the_contract(tmp_path: Path) -> None:
    bundle = _fixture_bundle(tmp_path)
    (bundle / "scene.png").write_bytes(b"not the picture the manifest describes")

    with pytest.raises(BundleError):
        approve(bundle, LocalBundleStore(tmp_path / "approved"))
    assert not (tmp_path / "approved").exists()


def _fixture_bundle(tmp_path: Path) -> Path:
    bundle = tmp_path / "bundle"
    shutil.copytree(CONTRACTS / "fixtures" / "city-market", bundle)
    (bundle / "preview.png").write_bytes(b"for the reviewer only")
    return bundle
