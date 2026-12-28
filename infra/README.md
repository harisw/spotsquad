# infra: the R2 buckets, in Terraform

| Resource | Why |
| --- | --- |
| `hidden-object-bundles` (private) | Approved bundles: `<level>/manifest.json`, `answer.json`, `scene.png`. The pipeline writes, the importer reads. Holds the answer keys, so it is never public. |
| `hidden-object-drafts` (private) | Levels waiting for review, and the pictures of rejected ones: `<run>/run.json` and `<run>/<level>/`. The pipeline service writes, the backend reads and deletes. A lifecycle rule deletes everything after 14 days. Holds answer keys, so it is never public. |
| `hidden-object-scenes` (public, r2.dev) | Scene pictures only, as `<level>-<sha8>.png`. Only the importer writes here. A CORS rule lets the game's origins (`game_origins`) draw them with WebGL. |
| R2 read/write token (made by hand, not by Terraform) | Read, write and list objects in those three buckets, and nothing else. Used by the pipeline and the backend. |

Terraform: `>= 1.9`, Cloudflare provider `~> 5.29` (pinned by `.terraform.lock.hcl`).

## Apply it (once)

1. **Install Terraform**: `winget install Hashicorp.Terraform`, then open a new Git Bash window.
2. **Create a token for Terraform itself.** In the dashboard: My Profile > API Tokens > Create
   Token > Custom token, scoped to your account, with one permission:
   - Account > Workers R2 Storage > Edit (creates the buckets, the r2.dev domain and the CORS rule)
3. **Fill in the variables:**
   ```bash
   cd infra
   cp terraform.tfvars.example terraform.tfvars   # git-ignored: account_id, cloudflare_api_token
   ```
4. **Init, plan, apply:**
   ```bash
   terraform init
   terraform plan      # read it: 3 buckets, 1 managed domain, 1 CORS rule, 1 lifecycle rule, nothing destroyed
   terraform apply
   ```
5. **Create the R2 read/write token by hand**, now that the buckets exist. In the dashboard:
   Storage & databases > R2 > Overview > API Tokens: Manage > Create Account API token, with:
   - Permissions: **Object Read & Write**
   - **Apply to specific buckets only**: `hidden-object-bundles`, `hidden-object-drafts` and
     `hidden-object-scenes`. A token made before the drafts bucket existed can be edited: add the bucket to it

   Create it, then copy the **Access Key ID** and **Secret Access Key** straight away: Cloudflare
   never shows the secret again. If you lose it, delete the token and make a new one.
6. **Pass the values to the programs that use them** (environment only, never a committed file):
   ```bash
   terraform output     # bundles_bucket, scenes_bucket, scenes_public_base_url, r2_endpoint
   ```
   - `pipeline/.env`: `R2_ACCESS_KEY_ID` and `R2_SECRET_ACCESS_KEY` (the token's key pair),
     `R2_BUNDLES_BUCKET` (= `bundles_bucket`) and `CLOUDFLARE_ACCOUNT_ID`.
   - The backend's environment: the same `R2_ACCESS_KEY_ID`, `R2_SECRET_ACCESS_KEY` and
     `CLOUDFLARE_ACCOUNT_ID`.
7. **Import into Spring**, from `backend/`, publishing scenes to the public bucket:
   ```bash
   CATALOG_SCENES_STORE=r2 CATALOG_SCENES_BASE_URL="$(terraform -chdir=../infra output -raw scenes_public_base_url)" \
     ./gradlew bootRun --args="--spring.main.web-application-type=none --catalog.import-from=r2://hidden-object-bundles"
   ```
   Without the two `CATALOG_SCENES_*` variables, scenes go to `frontend/public/levels` as in development.

## Turning public access off

`plan` warns that `cloudflare_r2_managed_domain.scenes` "cannot be destroyed from Terraform". That's
expected: the provider can switch r2.dev access on and off, but can't delete the setting. So:

- **To close public access**, set `scenes_public_access = false` in `terraform.tfvars` and apply. Don't
  delete the resource block: Terraform would forget it, and the bucket would stay public.
- **Before `terraform destroy`**, do the same first, then destroy. Check the result in the dashboard
  (the bucket's Settings > Public Development URL): this resource never reads its state back, so a change
  made by hand in the dashboard won't show up in `plan`.

## State

State is local (`terraform.tfstate`, git-ignored) because one person applies this. It holds no R2
keys (the token is made by hand), but `terraform.tfvars` holds Terraform's own token: keep both
out of Git, as `.gitignore` does.

**Trade-off of the hand-made R2 token:** Terraform's token can't create tokens, which is the safer
permission to hand out. In exchange, the R2 token's scope isn't in code or in a reviewed plan: if
it's lost, repeat step 5 by hand.

**Follow-up: move state into R2.** When a second person or a CI job applies, local state stops
working: two copies drift, and a lost laptop loses the record of what exists. R2 speaks S3, so the plan is:

1. Create another private bucket by hand, e.g. `hidden-object-tfstate`. State can't live in a bucket
   this configuration manages, or a `destroy` would delete its own record.
2. Add a `backend "s3"` block to `versions.tf` that points `endpoints.s3` at
   `https://<account_id>.r2.cloudflarestorage.com`, with `region = "auto"` and the skip-validation
   settings Cloudflare's [Terraform (AWS) example](https://developers.cloudflare.com/r2/examples/terraform-aws/)
   uses (`skip_credentials_validation`, `skip_region_validation`, `skip_requesting_account_id`).
3. Run `terraform init -migrate-state` with that bucket's key pair in `AWS_ACCESS_KEY_ID` and
   `AWS_SECRET_ACCESS_KEY`.

Cloudflare doesn't document an R2 state backend, so try it on a throwaway state first: it isn't
verified here.

## Checks (no account needed)

```bash
terraform fmt -check
terraform init -backend=false && terraform validate
```
