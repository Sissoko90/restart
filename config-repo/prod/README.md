# config-repo / prod — configuration de PRODUCTION (servie par git)

En production, `config-service` ne lit **pas** des fichiers locaux : il tourne
sous le profil `composite-git` (`CONFIG_BACKEND_PROFILE=composite-git`) et
**clone un dépôt git versionné**, dont il sert le dossier `prod/` (option
`search-paths: prod`). Voir `config-service/src/main/resources/application.yml`
et `docs/DEPLOIEMENT.md` §10.

## Pourquoi un dépôt git et pas des fichiers

- **Historique + revue** : chaque changement de config prod est un commit
  relisible, pas une modification silencieuse sur un disque.
- **Retour arrière** : revenir à un commit antérieur restaure la config exacte.
- **Séparation** : le dépôt de config prod peut être privé et distinct du code.

## Contrat (même structure que `config-repo/dev/`)

Ce dossier est le **gabarit** du dépôt git de prod. Pour chaque service un
fichier `<service>-prod.yml` (+ un `application-prod.yml` partagé), de même forme
que les fichiers `*-dev.yml`, mais avec :

- les **adresses de prod** (bases, Redis, Kafka, Consul, JWKS…) ;
- **aucun secret en clair** : chaque secret s'écrit `${vault.<clé>:}` — servi par
  le backend **Vault** du composite (Vault scellé + AppRole en lecture seule en
  prod). Pas de repli `.env` en prod.

## Mise en place (à faire quand le dépôt prod existera)

1. Créer un dépôt git **privé** de configuration (ex. `restart-config-prod`).
2. Y recopier cette arborescence `prod/` et y renseigner les vraies valeurs
   (jamais de secret : uniquement des placeholders `${vault.*}`).
3. Donner à config-service `CONFIG_GIT_URI`, `CONFIG_GIT_USERNAME`,
   `CONFIG_GIT_PASSWORD` (jeton lecture seule) via l'environnement `production`.
4. Alimenter Vault prod (AppRole) avec les secrets référencés.

Tant que le dépôt prod n'existe pas, la prod n'est pas activable — c'est
volontaire : `clone-on-start: true` fait échouer vite un démarrage mal
configuré, plutôt que de servir une config vide en silence.
