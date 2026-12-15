"""The BundleStore port as a private Cloudflare R2 bucket: the hand-off to the Spring importer.

R2 speaks the S3 API, so this is boto3 with R2's endpoint. The settings follow Cloudflare's boto3
example: the account's endpoint and region "auto" (boto3 requires a region; R2 ignores it).
"""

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
            path = folder / name
            self._client.put_object(
                Bucket=self._bucket,
                Key=f"{level}/{name}",
                Body=path.read_bytes(),
                ContentType=CONTENT_TYPES[path.suffix],
            )
        return f"r2://{self._bucket}/{level}/"
