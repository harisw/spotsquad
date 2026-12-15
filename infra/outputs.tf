output "bundles_bucket" {
  description = "R2_BUNDLES_BUCKET in pipeline/.env; the importer's bundle source (r2://<this>)."
  value       = cloudflare_r2_bucket.bundles.name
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

# R2's S3 API takes the token's id as the access key, and the SHA-256 of its value as the secret.
output "r2_access_key_id" {
  description = "R2_ACCESS_KEY_ID."
  value       = cloudflare_account_token.r2_read_write.id
}

output "r2_secret_access_key" {
  description = "R2_SECRET_ACCESS_KEY. Show it with: terraform output -raw r2_secret_access_key"
  value       = sha256(cloudflare_account_token.r2_read_write.value)
  sensitive   = true
}
