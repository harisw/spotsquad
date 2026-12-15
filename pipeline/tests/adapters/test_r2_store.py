import boto3
from botocore.stub import ANY, Stubber

from levelgen.adapters.r2_store import R2BundleStore
from tests.conftest import CONTRACTS

FIXTURE = CONTRACTS / "fixtures" / "city-market"


def test_uploads_the_manifest_last_and_says_where() -> None:
    # A real boto3 client with fake keys; the Stubber answers instead of the network.
    client = boto3.client(
        "s3",
        endpoint_url="https://account.r2.cloudflarestorage.com",
        aws_access_key_id="fake",
        aws_secret_access_key="fake",
        region_name="auto",
    )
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
