terraform {
  required_version = ">= 1.9"

  required_providers {
    cloudflare = {
      source  = "cloudflare/cloudflare"
      version = "~> 5.29"
    }
  }

  # State is local for now (git-ignored). README.md says how to move it into R2 later.
}

provider "cloudflare" {
  # A variable, not the CLOUDFLARE_API_TOKEN environment variable: pipeline/.env uses that name
  # for the Workers AI token, which can't manage R2 or tokens.
  api_token = var.cloudflare_api_token
}
