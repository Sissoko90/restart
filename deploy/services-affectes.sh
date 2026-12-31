#!/usr/bin/env bash
# =============================================================================
# Determine quels services sont AFFECTES par un ensemble de fichiers modifies.
#
#   git diff --name-only <base> <head> | ./deploy/services-affectes.sh
#   printf 'market-service/x\npom.xml\n'  | ./deploy/services-affectes.sh
#
# ENTREE  : chemins modifies (relatifs a la racine du depot), un par ligne, sur
#           STDIN.
# SORTIE  : noms de services a (re)construire/livrer, un par ligne, tries, uniques.
#
# REGLE — « juste le service concerne, pas tous » :
#   - un fichier sous <service>/            -> ce service.
#   - MAIS un changement du SOCLE PARTAGE force TOUS les services, car ils en
#     dependent a la compilation (image construite avec `-am`) :
#       * platform-commons/**   (le SDK partage, compile dans chaque image)
#       * pom.xml               (POM parent : versions, modules)
#       * Dockerfile            (recette commune a toutes les images)
#       * deploy/services.txt   (la liste elle-meme)
#       * config-repo/**        (config servie ; un service peut repartir dessus)
#   Ce choix est deliberement prudent : mieux vaut reconstruire de trop que de
#   livrer un service contre un socle qui a change sans lui.
#
# La liste des services connus vient de deploy/services.txt (source unique).
# =============================================================================
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SERVICES_FILE="${SERVICES_FILE:-$ROOT/deploy/services.txt}"

# Noms de services connus.
CONNUS=()
while read -r nom _http _mgmt; do
  [ -z "${nom:-}" ] && continue
  case "$nom" in \#*) continue;; esac
  CONNUS+=("$nom")
done < "$SERVICES_FILE"

# Fichiers modifies (stdin).
modifies=()
while IFS= read -r ligne; do
  [ -n "$ligne" ] && modifies+=("$ligne")
done

tous_les_services() { printf '%s\n' "${CONNUS[@]}" | sort -u; }

# Un changement du socle partage -> tous les services.
for f in "${modifies[@]:-}"; do
  case "$f" in
    platform-commons/*|pom.xml|Dockerfile|deploy/services.txt|config-repo/*)
      tous_les_services
      exit 0
      ;;
  esac
done

# Sinon : seulement les services dont le repertoire propre a change.
affectes=()
for f in "${modifies[@]:-}"; do
  top="${f%%/*}"                     # premier segment du chemin
  for s in "${CONNUS[@]}"; do
    if [ "$top" = "$s" ]; then affectes+=("$s"); fi
  done
done

[ "${#affectes[@]}" -gt 0 ] && printf '%s\n' "${affectes[@]}" | sort -u
exit 0
