"""The BundleStore and DraftStore ports as private Cloudflare R2 buckets.

R2 speaks the S3 API, so this is boto3 with R2's endpoint. The settings follow Cloudflare's boto3
example: the account's endpoint and region "auto" (boto3 requires a region; R2 ignores it).
"""

from collections.abc import Sequence
from pathlib import Path

import boto3
from botocore.client import BaseClient

from levelgen.application.ports import BUNDLE_FILES

CONTENT_TYPES = {".png": "image/png", ".json": "application/json"}


def r2_client(account_id: str, access_key_id: str, secret_access_key: str) -> BaseClient:
    return boto3.client(
        service_name="s3",
        endpoint_url=f"https://{account_id}.r2.cloudflarestorage.com",
        aws_access_key_id=access_key_id,
        aws_secret_access_key=secret_access_key,
        region_name="auto",
    )


class R2BundleStore:
    def __init__(self, client: BaseClient, bucket: str) -> None:
        self._client = client  # a boto3 S3 client; tests pass one wrapped in botocore's Stubber
        self._bucket = bucket

    def publish(self, level: str, folder: Path) -> str:
        for name in BUNDLE_FILES:
            _upload(self._client, self._bucket, f"{level}/{name}", folder / name)
        return f"r2://{self._bucket}/{level}/"


class R2DraftStore:
    """<run_id>/run.json, and <run_id>/<level>/ with its bundle or its rejected pictures."""

    def __init__(self, client: BaseClient, bucket: str) -> None:
        self._client = client
        self._bucket = bucket

    def run_ids(self) -> list[str]:
        ids: list[str] = []
        pages = self._client.get_paginator("list_objects_v2")
        for page in pages.paginate(Bucket=self._bucket, Delimiter="/"):  # only the top folders
            for folder in page.get("CommonPrefixes", []):
                ids.append(folder["Prefix"].removesuffix("/"))
        return ids

    def load_run(self, run_id: str) -> str | None:
        try:
            found = self._client.get_object(Bucket=self._bucket, Key=f"{run_id}/run.json")
        except self._client.exceptions.NoSuchKey:
            return None
        return found["Body"].read().decode("utf-8")

    def save_run(self, run_id: str, json: str) -> None:
        self._client.put_object(
            Bucket=self._bucket,
            Key=f"{run_id}/run.json",
            Body=json.encode("utf-8"),
            ContentType="application/json",
        )

    def save_level(self, run_id: str, level: str, folder: Path) -> None:
        for name in ("preview.png", *BUNDLE_FILES):
            _upload(self._client, self._bucket, f"{run_id}/{level}/{name}", folder / name)

    def save_rejected(self, run_id: str, level: str, pictures: Sequence[Path]) -> None:
        for number, picture in enumerate(pictures, start=1):
            key = f"{run_id}/{level}/rejected-{number}.png"
            _upload(self._client, self._bucket, key, picture)


def _upload(client: BaseClient, bucket: str, key: str, file: Path) -> None:
    client.put_object(
        Bucket=bucket,
        Key=key,
        Body=file.read_bytes(),
        ContentType=CONTENT_TYPES[file.suffix],
    )
