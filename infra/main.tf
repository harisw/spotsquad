# Two buckets, because the answer key must never be public. A bucket is public or it isn't:
# one bucket with a public scenes/ folder would be one setting away from leaking every answer.
resource "cloudflare_r2_bucket" "bundles" {
  account_id = var.account_id
  name       = var.bundles_bucket_name
}

resource "cloudflare_r2_bucket" "scenes" {
  account_id = var.account_id
  name       = var.scenes_bucket_name
}

# Public read access for the scenes only, on a Cloudflare-managed r2.dev domain. r2.dev is
# rate-limited and meant for development; a custom domain is the production follow-up.
resource "cloudflare_r2_managed_domain" "scenes" {
  account_id  = var.account_id
  bucket_name = cloudflare_r2_bucket.scenes.name
  enabled     = true
}

# The game draws scenes with WebGL, which only accepts a picture from another origin if the
# response carries CORS headers for the page's origin.
resource "cloudflare_r2_bucket_cors" "scenes" {
  account_id  = var.account_id
  bucket_name = cloudflare_r2_bucket.scenes.name
  rules = [{
    id = "game-reads-scenes"
    allowed = {
      methods = ["GET", "HEAD"]
      origins = var.game_origins
    }
    max_age_seconds = 3600
  }]
}

# "Bucket Item Write" can read, write and list objects, but only in the buckets named below:
# it can't create or delete buckets, or touch anything else in the account.
data "cloudflare_account_api_token_permission_groups_list" "r2_bucket_item_write" {
  account_id = var.account_id
  name       = "Workers%20R2%20Storage%20Bucket%20Item%20Write" # the filter must be URL-encoded
}

locals {
  # Cloudflare's resource name for one bucket: <account>_<jurisdiction>_<bucket>.
  bucket_resource = "com.cloudflare.edge.r2.bucket.${var.account_id}_default"
}

resource "cloudflare_account_token" "r2_read_write" {
  account_id = var.account_id
  name       = "hidden-object R2 read/write"

  policies = [{
    effect = "allow"
    permission_groups = [
      { id = data.cloudflare_account_api_token_permission_groups_list.r2_bucket_item_write.result[0].id },
    ]
    resources = jsonencode({
      "${local.bucket_resource}_${cloudflare_r2_bucket.bundles.name}" = "*"
      "${local.bucket_resource}_${cloudflare_r2_bucket.scenes.name}"  = "*"
    })
  }]
}
