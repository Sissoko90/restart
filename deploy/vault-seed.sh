#!/usr/bin/env bash
# =============================================================================
# Alimente Vault (KV v2, chemin secret/application) avec les secrets de la
# plateforme, pour que config-service les serve quand il tourne sous le profil
# `composite` (CONFIG_BACKEND_PROFILE=composite).
#
#   ./deploy/vault-seed.sh
#
# D'OU VIENNENT LES VALEURS : de l'environnement (.env charge ci-dessous). Ce
# script RECOPIE donc dans Vault les secrets deja connus en dev — Vault devient
# la source PRIORITAIRE, .env restant le repli. Une variable absente est
# ignoree (pas de secret vide ecrit).
#
# CONVENTION DE CLE : chaque secret est stocke sous `vault.<nom>` et reference
# dans config-repo par ${vault.<nom>:${ENV:}} (Vault d'abord, .env ensuite).
#
# DEV UNIQUEMENT : utilise le token root du Vault en mode dev. En PROD, les
# secrets sont poses par un flux distinct (Vault scelle, AppRole, politiques) —
# voir docs/DEPLOIEMENT.md. Ne jamais versionner les valeurs.
# =============================================================================
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

# Lit une variable depuis .env SANS executer le fichier.
#
# On NE source PAS .env : certaines valeurs (mots de passe d'application e-mail,
# par ex.) contiennent des espaces sans guillemets, et `. ./.env` les
# interpreterait comme des commandes (« qoia: command not found ») en abandonnant
# tout le script sous `set -e`. Ici la valeur est lue litteralement, jamais
# passee au shell.
valeur_env() {
  local cle="$1" brut
  [ -f .env ] || return 0
  brut="$(grep -E "^${cle}=" .env | tail -n1)" || return 0
  brut="${brut#*=}"                        # retire « cle= »
  case "$brut" in                          # retire les guillemets englobants
    \"*\") brut="${brut#\"}"; brut="${brut%\"}";;
    \'*\') brut="${brut#\'}"; brut="${brut%\'}";;
  esac
  printf '%s' "$brut"
}

VAULT_CONTAINER="${VAULT_CONTAINER:-vault}"
VAULT_PATH="${VAULT_PATH:-secret/application}"

# Token OBLIGATOIRE, pas de defaut devinable (meme regle que docker-compose.yml).
# Environnement exporte d'abord, sinon lu dans .env ; echec si aucun des deux.
# `docker exec` l'herite par son NOM (-e VAULT_TOKEN) : jamais dans argv.
VAULT_TOKEN="${VAULT_TOKEN:-$(valeur_env VAULT_TOKEN)}"
: "${VAULT_TOKEN:?VAULT_TOKEN requis (le poser dans .env)}"
export VAULT_TOKEN

# Correspondance  cle-vault : NOM_DE_VARIABLE_ENV
# Ajouter ici chaque secret a basculer vers Vault (le placeholder correspondant
# dans config-repo devient ${vault.<cle>:${ENV:}}).
MAPPING=(
  "vault.redis-password:REDIS_PASSWORD"
  "vault.db-password:DB_PASSWORD"
)

# Construit un objet JSON {cle_vault: valeur, ...} pour `vault kv put - ` (lu sur
# STDIN), plutot que des paires `cle=valeur` en ARGUMENTS.
#
# Pourquoi stdin : une valeur passee en argument de `docker exec ... vault kv put
# cle=SECRET` est visible dans la table des processus (ps, /proc/*/cmdline) de
# l'hote comme du conteneur (CWE-214). En JSON sur stdin, le secret ne traverse
# jamais argv. Les valeurs sont injectees a jq par l'ENVIRONNEMENT (env.VAR), pas
# en argument non plus — seuls les NOMS de cles (non secrets) sont dans le filtre.
filtre_jq='{}'
jq_env=()
n=0
for entree in "${MAPPING[@]}"; do
  cle_vault="${entree%%:*}"
  var_env="${entree##*:}"
  valeur="${!var_env:-}"                    # d'abord l'environnement exporte
  [ -z "$valeur" ] && valeur="$(valeur_env "$var_env")"  # sinon, lu dans .env
  if [ -z "$valeur" ]; then
    echo "⏭️  $var_env absent de l'environnement — $cle_vault non ecrit."
    continue
  fi
  tmp="SEED_VAL_$n"
  export "$tmp=$valeur"                     # valeur dans l'env, jamais dans argv
  jq_env+=(--arg "k$n" "$cle_vault")        # nom de cle (non secret) seulement
  filtre_jq="$filtre_jq + {(\$k$n): env.$tmp}"
  n=$((n+1))
  echo "✓ $cle_vault  ←  \$$var_env"
done

if [ "$n" -eq 0 ]; then
  echo "Rien a ecrire (aucune variable source presente). Charger .env d'abord." >&2
  exit 1
fi

echo "──────────────────────────────────────────────────────────────"
echo "Ecriture dans Vault ($VAULT_CONTAINER) : $VAULT_PATH"
# jq lit les valeurs dans l'environnement ; le JSON est pipe sur STDIN de
# `vault kv put -`. VAULT_TOKEN passe par son NOM (herite), jamais en clair.
jq -n "${jq_env[@]}" "$filtre_jq" \
  | docker exec -i -e VAULT_TOKEN -e VAULT_ADDR="http://127.0.0.1:8200" \
      "$VAULT_CONTAINER" vault kv put "$VAULT_PATH" -

echo "──────────────────────────────────────────────────────────────"
echo "✅ Secrets poses. Verifier (exporter VAULT_TOKEN d'abord) :"
echo "   docker exec -e VAULT_TOKEN -e VAULT_ADDR=http://127.0.0.1:8200 $VAULT_CONTAINER vault kv get $VAULT_PATH"
