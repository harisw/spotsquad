variable "account_id" {
  description = "Cloudflare account id (dashboard: Account home > the account > Account ID)."
  type        = string
}

variable "cloudflare_api_token" {
  description = "Token Terraform itself uses: Workers R2 Storage Write and Account API Tokens Write."
  type        = string
  sensitive   = true
}

variable "bundles_bucket_name" {
  description = "Private bucket: approved bundles, answer keys included. Never public."
  type        = string
  default     = "hidden-object-bundles"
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
