#!/usr/bin/env bash
# Executar uma vez no Cloud Shell com conta administradora de fluia-aaac3.
# Não cria chave privada: habilita OIDC restrito ao workflow/branch do fork.
set -euo pipefail
if [[ "${1:-}" != "--apply" ]]; then
  echo 'Revise o script e execute: bash scripts/configure_distribution_google.sh --apply'
  exit 2
fi
project_id='fluia-aaac3'
project_number='955809889612'
repo_id='1480078086'
owner_id='32016473'
repo='nkborba/Residencia_IA_CPS_FluIA'
pool='fluia-github'
provider='android-distribution'
service_account="fluia-distribution@${project_id}.iam.gserviceaccount.com"
actual_number="$(gcloud projects describe "$project_id" --format='value(projectNumber)')"
[[ "$actual_number" == "$project_number" ]] || { echo 'Projeto não corresponde ao esperado'; exit 1; }
gcloud services enable iam.googleapis.com iamcredentials.googleapis.com sts.googleapis.com \
  firebaseappdistribution.googleapis.com --project="$project_id"
if ! gcloud iam service-accounts describe "$service_account" --project="$project_id" >/dev/null 2>&1; then
  gcloud iam service-accounts create fluia-distribution --project="$project_id" \
    --display-name='FluIA GitHub App Distribution'
fi
gcloud projects add-iam-policy-binding "$project_id" \
  --member="serviceAccount:$service_account" --role=roles/firebaseappdistro.admin --condition=None >/dev/null
if ! gcloud iam workload-identity-pools describe "$pool" --location=global --project="$project_id" >/dev/null 2>&1; then
  gcloud iam workload-identity-pools create "$pool" --location=global --project="$project_id" \
    --display-name='FluIA GitHub'
fi
condition="assertion.repository_id == '$repo_id' && assertion.repository_owner_id == '$owner_id' && assertion.ref == 'refs/heads/androidAPI' && assertion.workflow_ref == '$repo/.github/workflows/android-distribution.yml@refs/heads/androidAPI'"
mapping='google.subject=assertion.sub,attribute.repository_id=assertion.repository_id,attribute.repository_owner_id=assertion.repository_owner_id'
if gcloud iam workload-identity-pools providers describe "$provider" \
  --workload-identity-pool="$pool" --location=global --project="$project_id" >/dev/null 2>&1; then
  gcloud iam workload-identity-pools providers update-oidc "$provider" \
    --workload-identity-pool="$pool" --location=global --project="$project_id" \
    --issuer-uri=https://token.actions.githubusercontent.com \
    --attribute-mapping="$mapping" --attribute-condition="$condition"
else
  gcloud iam workload-identity-pools providers create-oidc "$provider" \
    --workload-identity-pool="$pool" --location=global --project="$project_id" \
    --issuer-uri=https://token.actions.githubusercontent.com \
    --attribute-mapping="$mapping" --attribute-condition="$condition"
fi
gcloud iam service-accounts add-iam-policy-binding "$service_account" --project="$project_id" \
  --role=roles/iam.workloadIdentityUser \
  --member="principalSet://iam.googleapis.com/projects/$project_number/locations/global/workloadIdentityPools/$pool/attribute.repository_id/$repo_id" >/dev/null
printf 'Configurado: projects/%s/locations/global/workloadIdentityPools/%s/providers/%s\n' "$project_number" "$pool" "$provider"
echo 'Próximo passo: testar uma distribuição manual no GitHub. Nenhuma chave administrativa foi criada.'
