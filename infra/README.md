# infra: the R2 buckets, in Terraform

| Resource | Why |
| --- | --- |
| `hidden-object-bundles` (private) | Approved bundles: `<level>/manifest.json`, `answer.json`, `scene.png`. The pipeline writes, the importer reads. Holds the answer keys, so it is never public. |
| `hidden-object-scenes` (public, r2.dev) | Scene pictures only, as `<level>-<sha8>.png`. Only the importer writes here. A CORS rule lets the game's origins (`game_origins`) draw them with WebGL. |
| `hidden-object R2 read/write` token | Read, write and list objects in those two buckets, and nothing else. Used by the pipeline and the backend. |

Terraform: `>= 1.9`, Cloudflare provider `~> 5.29` (pinned by `.terraform.lock.hcl`).

## Apply it (Hari, once)

1. **Install Terraform**: `winget install Hashicorp.Terraform`, then open a new Git Bash window.
2. **Create a token for Terraform itself.** In the dashboard: My Profile > API Tokens > Create
   Token > Custom token, scoped to your account, with:
   - Account > Workers R2 Storage > Edit (creates the buckets and the r2.dev domain)
   - Account > Account API Tokens > Edit (creates the scoped R2 token)
3. **Fill in the variables:**
   ```bash
   cd infra
   cp terraform.tfvars.example terraform.tfvars   # git-ignored: account_id, cloudflare_api_token
   ```
4. **Init, plan, apply:**
   ```bash
   terraform init
   terraform plan      # read it: 2 buckets, 1 managed domain, 1 token, nothing destroyed
   terraform apply
   ```
5. **Copy the outputs where they're used:**
   ```bash
   terraform output                                 # names and URLs
   terraform output -raw r2_secret_access_key       # the secret, shown on request only
   ```
   - `pipeline/.env`: `R2_ACCESS_KEY_ID`, `R2_SECRET_ACCESS_KEY`, `R2_BUNDLES_BUCKET` (= `bundles_bucket`).
   - The backend's environment (never `application.yaml`): `R2_ACCESS_KEY_ID`, `R2_SECRET_ACCESS_KEY`
     (the same pair) and `CLOUDFLARE_ACCOUNT_ID`.
6. **Import into Spring**, from `backend/`, publishing scenes to the public bucket:
   ```bash
   CATALOG_SCENES_STORE=r2 CATALOG_SCENES_BASE_URL="$(terraform -chdir=../infra output -raw scenes_public_base_url)" \
     ./gradlew bootRun --args="--spring.main.web-application-type=none --catalog.import-from=r2://hidden-object-bundles"
   ```
   Without the two `CATALOG_SCENES_*` variables, scenes go to `frontend/public/levels` as in development.

## State

State is local (`terraform.tfstate`, git-ignored) because only Hari applies this. The state file
holds the token's value in plain text: don't share it, and don't commit it.

**Follow-up: move state into R2.** When a second person or a CI job applies, local state stops
working: two copies drift, and a lost laptop loses the record of what exists. R2 speaks S3, so the plan is:

1. Create a third, private bucket by hand, e.g. `hidden-object-tfstate`. State can't live in a bucket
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
