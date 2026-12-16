# Separate buckets, because the answer key must never be public. A bucket is public or it isn't:
# one bucket with a public scenes/ folder would be one setting away from leaking every answer.
resource "cloudflare_r2_bucket" "bundles" {
  account_id = var.account_id
  name       = var.bundles_bucket_name
}

resource "cloudflare_r2_bucket" "scenes" {
  account_id = var.account_id
  name       = var.scenes_bucket_name
}

# Generated levels that nobody has approved yet, with their answer keys: private, like the bundles.
resource "cloudflare_r2_bucket" "drafts" {
  account_id = var.account_id
  name       = var.drafts_bucket_name
}

# A reviewed draft is deleted at once. This removes the ones nobody looked at.
resource "cloudflare_r2_bucket_lifecycle" "drafts" {
  account_id  = var.account_id
  bucket_name = cloudflare_r2_bucket.drafts.name
  rules = [{
    id         = "delete-old-drafts"
    enabled    = true
    conditions = { prefix = "" }
    delete_objects_transition = {
      condition = {
        type    = "Age"
        max_age = 14 * 24 * 60 * 60 # seconds
      }
    }
  }]
}

# Public read access for the scenes only, on a Cloudflare-managed r2.dev domain. r2.dev is
# rate-limited and meant for development; a custom domain is the production follow-up.
# Terraform can't destroy this resource: deleting the block (or `terraform destroy`) only drops it
# from state and leaves the bucket public. To close access, set scenes_public_access = false and
# apply; that's an update, which works. See README.md, "Turning public access off".
resource "cloudflare_r2_managed_domain" "scenes" {
  account_id  = var.account_id
  bucket_name = cloudflare_r2_bucket.scenes.name
  enabled     = var.scenes_public_access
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

# The R2 read/write token isn't here: it's created by hand in the dashboard (see README.md), so the
# token Terraform runs with needs no permission to create tokens.
