-- Registre de l'export RGPD (droit d'acces, art. 15) : miroir du registre
-- d'effacement (V2), mais l'inverse dans l'intention. L'effacement DETRUIT et
-- ne garde qu'une preuve ; l'export RASSEMBLE, assemble une archive, et garde
-- la preuve de ce qui a ete collecte, service par service.
--
-- Ces tables ne contiennent AUCUNE donnee personnelle : seulement l'identifiant
-- technique du porteur et le chemin de l'archive (stockee hors base, dans
-- media-service, derriere une URL signee a duree courte). La charge utile
-- personnelle ne vit jamais ici.

CREATE TABLE IF NOT EXISTS export_requests (
    id            VARCHAR(36)  PRIMARY KEY,
    subject_id    VARCHAR(36)  NOT NULL,
    requested_at  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    requested_by  VARCHAR(36),
    -- EN_COURS : assemblage en arriere-plan ; PRET : archive disponible ;
    -- ECHEC : l'assemblage n'a pas abouti (voir les parts pour le detail).
    statut        VARCHAR(20)  NOT NULL DEFAULT 'EN_COURS',
    -- Chemin de l'objet dans media-service. Jamais une URL : l'URL signee est
    -- regeneree a chaque telechargement, avec une echeance courte.
    archive_path  VARCHAR(500),
    completed_at  TIMESTAMP,
    created_at    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at    TIMESTAMP
);
CREATE INDEX IF NOT EXISTS idx_export_requests_subject ON export_requests (subject_id);

CREATE TABLE IF NOT EXISTS export_parts (
    id            VARCHAR(36)  PRIMARY KEY,
    request_id    VARCHAR(36)  NOT NULL,
    service_name  VARCHAR(60)  NOT NULL,
    -- OK : fragment collecte ; VIDE : le service ne detient rien sur ce porteur
    -- (reponse valide, pas une anomalie) ; ECHEC : le service n'a pas repondu.
    statut        VARCHAR(20)  NOT NULL,
    octets        INTEGER      NOT NULL DEFAULT 0,
    details       VARCHAR(500),
    collected_at  TIMESTAMP    NOT NULL,
    created_at    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at    TIMESTAMP,
    CONSTRAINT fk_export_part_request FOREIGN KEY (request_id)
        REFERENCES export_requests (id) ON DELETE CASCADE,
    CONSTRAINT uk_export_part_request_service UNIQUE (request_id, service_name)
);
CREATE INDEX IF NOT EXISTS idx_export_parts_request ON export_parts (request_id);
