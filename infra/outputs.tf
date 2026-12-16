output "bundles_bucket" {
  description = "R2_BUNDLES_BUCKET in pipeline/.env; the importer's bundle source (r2://<this>)."
  value       = cloudflare_r2_bucket.bundles.name
}

output "drafts_bucket" {
  description = "Where the pipeline service leaves levels for review."
  value       = cloudflare_r2_bucket.drafts.name
}

output "scenes_bucket" {
  description = "Where the importer publishes scene pictures."
  value       = cloudflare_r2_bucket.scenes.name
}

output "scenes_public_base_url" {
  description = "Base URL players load scenes from: the importer builds image_url on it."
  value       = "https://${cloudflare_r2_managed_domain.scenes.domain}"
}

output "r2_endpoint" {
  description = "S3 API endpoint for both buckets."
  value       = "https://${var.account_id}.r2.cloudflarestorage.com"
}
