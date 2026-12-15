variable "account_id" {
  description = "Cloudflare account id (dashboard: Account home > the account > Account ID)."
  type        = string
}

variable "cloudflare_api_token" {
  description = "Token Terraform itself uses: Account > Workers R2 Storage > Edit."
  type        = string
  sensitive   = true
}

variable "bundles_bucket_name" {
  description = "Private bucket: approved bundles, answer keys included. Never public."
  type        = string
  default     = "hidden-object-bundles"
}

variable "drafts_bucket_name" {
  description = "Private bucket: levels waiting for review, answer keys included. Never public."
  type        = string
  default     = "hidden-object-drafts"
}

variable "scenes_bucket_name" {
  description = "Public bucket: scene pictures only, written by the Spring importer."
  type        = string
  default     = "hidden-object-scenes"
}

variable "game_origins" {
  description = "Origins the game runs on: their pages may draw scenes from the public bucket."
  type        = list(string)
  default     = ["http://localhost:3000"]
}

variable "scenes_public_access" {
  description = "Serve the scenes bucket on r2.dev. Set false and apply to close it: removing the resource won't."
  type        = bool
  default     = true
}
