#!/usr/bin/env bash
# =============================================================================
# Récupération d'accès administrateur — « bris de glace » (hors-bande)
#
# POURQUOI UN SCRIPT, ET PAS UNE PAGE WEB
# ---------------------------------------
# La console de secours de interface-service (`/maintenance/**`) sert quand les
# administrateurs sont VERROUILLÉS. Sa sécurité tient à deux choses : être
# HORS-BANDE (on ne l'expose pas sur la passerelle publique) et exiger deux
# secrets (X-Admin-Secret + clé dure de maintenance) + les identifiants admin.
# L'exposer via une UI web publique élargirait la surface d'attaque de la
# passerelle pour une opération utilisée une fois par an. Cet outil frappe donc
# interface-service EN DIRECT (:8088) EN LOOPBACK : il doit tourner SUR l'hôte
# d'interface-service (shell local ou `docker exec`), pas depuis une autre
# machine — GatewayAccessFilter n'accepte /maintenance/** que depuis 127.0.0.1.
#
# SECRETS HORS DE L'ARGV
# ----------------------
# Aucun secret (clé admin, clé de maintenance, jeton, mot de passe, clé de
# récupération) ne passe en ARGUMENT de commande : `ps` les exposerait aux
# autres comptes de la machine. Les en-têtes sensibles vont dans un fichier de
# config `curl -K` en 0600 ; les corps JSON sont transmis par STDIN ; les
# valeurs des constructeurs JSON Python passent par l'ENVIRONNEMENT. Tout est
# écrit dans un répertoire temporaire 0700 supprimé à la sortie (trap).
#
# FLUX
#   1. POST /maintenance/auth : X-Admin-Secret + X-Maintenance-Identifier,
#      corps {phoneNumber, password, totpCode} -> jeton de maintenance.
#   2. L'opération choisie, avec « Authorization: Bearer <jeton> ».
#
# USAGE
#   ./scripts/recuperation-admin.sh <operation>
#   operations : audit | unlock | change-credentials | regenerate-totp | totp-config
#
# SECRETS D'INFRA : ADMIN_SECRET_KEY et MAINTENANCE_SECRET_KEY sont lus dans .env
# si présents, sinon demandés à la saisie masquée.
# =============================================================================
set -u

cd "$(dirname "$0")/.." || exit 1

# HORS-BANDE, EN DIRECT SUR interface-service, EN LOOPBACK.
#
# La console de secours n'est PAS routée par la passerelle publique : ce serait
# un endpoint privilégié ouvert en permanence sur Internet. interface-service la
# laisse joindre UNIQUEMENT en loopback (GatewayAccessFilter) — donc ce script
# doit tourner SUR l'hôte d'interface-service (shell local, ou `docker exec`
# dans le conteneur). La signature HMAC de la passerelle n'est alors pas requise.
# Prérequis : être sur la machine qui exécute interface-service, port 8088.
URL="${INTERFACE_SERVICE_URL:-http://127.0.0.1:8088}"
BASE="/maintenance"

operation="${1:-}"
case "$operation" in
  audit|unlock|change-credentials|regenerate-totp|totp-config) : ;;
  *)
    echo "Usage : $0 <operation>"
    echo "  audit             — audit de sécurité du compte admin (lecture)"
    echo "  unlock            — déverrouiller le compte admin"
    echo "  regenerate-totp   — régénérer le secret TOTP de l'admin"
    echo "  totp-config       — relire la configuration TOTP de l'admin"
    echo "  change-credentials— changer courriel/téléphone/mot de passe (exige la clé de récupération du jour)"
    exit 2
    ;;
esac

# --- Répertoire temporaire 0700, effacé à la sortie quoi qu'il arrive ---------
SECUR=$(mktemp -d "${TMPDIR:-/tmp}/recup-admin.XXXXXX") || { echo "mktemp a échoué"; exit 1; }
chmod 700 "$SECUR"
trap 'rm -rf "$SECUR"' EXIT INT TERM

# --- Secrets d'infrastructure : .env d'abord, sinon saisie masquée -----------
# On ne lit QUE ces deux clés dans .env (pas de `source` du fichier entier).
lire_env() { grep -E "^$1=" .env 2>/dev/null | head -1 | cut -d= -f2-; }

ADMIN_SECRET_KEY="${ADMIN_SECRET_KEY:-$(lire_env ADMIN_SECRET_KEY)}"
MAINTENANCE_SECRET_KEY="${MAINTENANCE_SECRET_KEY:-$(lire_env MAINTENANCE_SECRET_KEY)}"

if [ -z "$ADMIN_SECRET_KEY" ]; then
  read -r -s -p "X-Admin-Secret (secret admin) : " ADMIN_SECRET_KEY; echo
fi
if [ -z "$MAINTENANCE_SECRET_KEY" ]; then
  read -r -s -p "X-Maintenance-Identifier (clé dure de maintenance) : " MAINTENANCE_SECRET_KEY; echo
fi

# --- Encodage JSON sûr : la valeur arrive par STDIN, jamais en argv ----------
json() { python3 -c 'import json,sys;print(json.dumps(sys.stdin.read()))'; }

# --- Identifiants admin pour /maintenance/auth -------------------------------
read -r -p "Téléphone admin (ex. +223…) : " PHONE
read -r -s -p "Mot de passe admin : " PASSWORD; echo
read -r -p "Code TOTP (6 chiffres) : " TOTP

# En-têtes d'auth dans un fichier de config curl (-K), en 0600 : les secrets ne
# figurent pas dans la ligne de commande. `header` et `data` y sont lus par curl.
HDR_AUTH="$SECUR/auth.conf"
( umask 177
  {
    printf 'header = "X-Admin-Secret: %s"\n' "$ADMIN_SECRET_KEY"
    printf 'header = "X-Maintenance-Identifier: %s"\n' "$MAINTENANCE_SECRET_KEY"
    printf 'header = "Content-Type: application/json"\n'
  } > "$HDR_AUTH" )

# Corps JSON construit en mémoire (valeurs encodées via STDIN) puis transmis à
# curl par STDIN (--data-binary @-) : le mot de passe n'est jamais dans l'argv.
AUTH_BODY=$(printf '{"phoneNumber":%s,"password":%s,"totpCode":%s}' \
  "$(printf '%s' "$PHONE"    | json)" \
  "$(printf '%s' "$PASSWORD" | json)" \
  "$(printf '%s' "$TOTP"     | json)")

echo "→ Authentification maintenance sur $URL …"
AUTH_JSON=$(printf '%s' "$AUTH_BODY" | curl -s -S -X POST -K "$HDR_AUTH" --data-binary @- "$URL$BASE/auth")

TOKEN=$(printf '%s' "$AUTH_JSON" | python3 -c 'import json,sys
try:
    print(json.load(sys.stdin).get("token",""))
except Exception:
    print("")')

if [ -z "$TOKEN" ]; then
  echo "✗ Authentification refusée. Réponse du serveur :"
  printf '%s\n' "$AUTH_JSON"
  exit 1
fi
echo "✓ Jeton de maintenance obtenu (valable ~1 h)."

# En-têtes des opérations : le jeton Bearer dans le fichier de config 0600.
HDR_OP="$SECUR/op.conf"
( umask 177
  {
    printf 'header = "Authorization: Bearer %s"\n' "$TOKEN"
    printf 'header = "Content-Type: application/json"\n'
  } > "$HDR_OP" )

# appel <METHODE> <CHEMIN> [CORPS_JSON]
# Le corps (s'il existe) part par STDIN ; aucun secret en argv.
appel() {
  local methode="$1" chemin="$2" corps="${3-}"
  if [ -n "$corps" ]; then
    printf '%s' "$corps" | curl -s -S -X "$methode" -K "$HDR_OP" --data-binary @- "$URL$chemin"
  else
    curl -s -S -X "$methode" -K "$HDR_OP" "$URL$chemin"
  fi
}

echo "→ Opération : $operation"
case "$operation" in
  audit)
    REPONSE=$(appel GET "$BASE/security-audit")
    ;;
  unlock)
    REPONSE=$(appel POST "$BASE/unlock-account")
    ;;
  regenerate-totp)
    read -r -s -p "Mot de passe admin (confirmation) : " P; echo
    CORPS=$(printf '{"password":%s}' "$(printf '%s' "$P" | json)")
    REPONSE=$(appel POST "$BASE/regenerate-totp" "$CORPS")
    ;;
  totp-config)
    read -r -s -p "Mot de passe admin (confirmation) : " P; echo
    CORPS=$(printf '{"password":%s}' "$(printf '%s' "$P" | json)")
    REPONSE=$(appel POST "$BASE/totp-config" "$CORPS")
    ;;
  change-credentials)
    read -r -p "Nouveau courriel (vide = inchangé) : " NEW_EMAIL
    read -r -p "Nouveau téléphone (vide = inchangé) : " NEW_PHONE
    read -r -s -p "Nouveau mot de passe : " NEW_PW; echo
    read -r -s -p "Clé de récupération du jour (reçue par e-mail) : " RECOVERY; echo
    # Valeurs passées par l'ENVIRONNEMENT (os.environ), jamais en argv.
    CORPS=$(NEW_EMAIL="$NEW_EMAIL" NEW_PHONE="$NEW_PHONE" NEW_PW="$NEW_PW" RECOVERY="$RECOVERY" \
      python3 -c 'import json,os
print(json.dumps({
    "email": os.environ["NEW_EMAIL"],
    "phoneNumber": os.environ["NEW_PHONE"],
    "newPassword": os.environ["NEW_PW"],
    "recoverySecret": os.environ["RECOVERY"],
}))')
    REPONSE=$(appel POST "$BASE/change-credentials" "$CORPS")
    ;;
esac

echo "── Réponse ──"
printf '%s' "$REPONSE" | python3 -m json.tool 2>/dev/null || printf '%s\n' "$REPONSE"
