from pathlib import Path

import boto3
from botocore.client import BaseClient
from botocore.stub import ANY, Stubber

from levelgen.adapters.r2_store import R2BundleStore, R2DraftStore
from tests.conftest import CONTRACTS

FIXTURE = CONTRACTS / "fixtures" / "city-market"


def fake_client() -> BaseClient:
    """A real boto3 client with fake keys; the Stubber answers instead of the network."""
    return boto3.client(
        "s3",
        endpoint_url="https://account.r2.cloudflarestorage.com",
        aws_access_key_id="fake",
        aws_secret_access_key="fake",
        region_name="auto",
    )


def test_a_run_nobody_started_is_none_not_an_error() -> None:
    client = fake_client()
    with Stubber(client) as stub:
        stub.add_client_error("get_object", "NoSuchKey", http_status_code=404)
        assert R2DraftStore(client, "drafts").load_run("daily-2026-12-19") is None


def test_lists_the_runs_over_every_page() -> None:
    client = fake_client()
    asked = {"Bucket": "drafts", "Delimiter": "/"}
    with Stubber(client) as stub:
        first = {
            "CommonPrefixes": [{"Prefix": "daily-2026-12-19/"}],
            "IsTruncated": True,
            "NextContinuationToken": "more",
        }
        stub.add_response("list_objects_v2", first, asked)
        last = {"CommonPrefixes": [{"Prefix": "manual-1/"}], "IsTruncated": False}
        stub.add_response("list_objects_v2", last, {**asked, "ContinuationToken": "more"})
        assert R2DraftStore(client, "drafts").run_ids() == ["daily-2026-12-19", "manual-1"]


def test_a_draft_goes_under_its_run_with_the_manifest_last(tmp_path: Path) -> None:
    names = ["preview.png", "scene.png", "answer.json", "manifest.json"]
    for name in names:
        (tmp_path / name).write_bytes(b"x")
    client = fake_client()
    with Stubber(client) as stub:
        for name in names:
            stub.add_response(
                "put_object",
                {},
                {
                    "Bucket": "drafts",
                    "Key": f"run-1/run-1-001/{name}",
                    "Body": b"x",
                    "ContentType": ANY,
                },
            )
        R2DraftStore(client, "drafts").save_level("run-1", "run-1-001", tmp_path)
        stub.assert_no_pending_responses()


def test_rejected_pictures_are_numbered_by_attempt(tmp_path: Path) -> None:
    pictures = [tmp_path / "a1-scene.png", tmp_path / "a2-scene.png"]
    client = fake_client()
    with Stubber(client) as stub:
        for number, picture in enumerate(pictures, start=1):
            picture.write_bytes(b"x")
            expected = {
                "Bucket": "drafts",
                "Key": f"run-1/run-1-001/rejected-{number}.png",
                "Body": b"x",
                "ContentType": "image/png",
            }
            stub.add_response("put_object", {}, expected)
        R2DraftStore(client, "drafts").save_rejected("run-1", "run-1-001", pictures)
        stub.assert_no_pending_responses()


def test_uploads_the_manifest_last_and_says_where() -> None:
    client = fake_client()
    with Stubber(client) as stub:
        for name, content_type in [
            ("scene.png", "image/png"),
            ("answer.json", "application/json"),
            ("manifest.json", "application/json"),
        ]:
            stub.add_response(
                "put_object",
                {},
                {
                    "Bucket": "bundles",
                    "Key": f"city-market/{name}",
                    "Body": ANY,
                    "ContentType": content_type,
                },
            )

        where = R2BundleStore(client, "bundles").publish("city-market", FIXTURE)

        stub.assert_no_pending_responses()
    assert where == "r2://bundles/city-market/"
