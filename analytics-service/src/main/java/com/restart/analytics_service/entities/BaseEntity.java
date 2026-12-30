package com.restart.analytics_service.entities;

import lombok.Getter;
import lombok.Setter;
import org.springframework.data.annotation.Id;
import org.springframework.data.relational.core.mapping.Column;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Socle commun des entites R2DBC : identifiant et horodatages d'audit.
 *
 * <h2>L'identifiant est produit par la BASE</h2>
 *
 * Meme choix qu'order-service / delivery-service, et NON geo-service :
 * {@code id} reste nul jusqu'a l'insertion, et {@code gen_random_uuid()} le
 * produit (voir {@code V1__socle_analytics.sql}). C'est ce qui dispense ce
 * service de {@code Persistable} : Spring Data R2DBC decide qu'une ligne est
 * neuve a l'identifiant nul, et il l'est tant que personne ne l'assigne.
 *
 * <p>Regle a tenir : ne jamais appeler {@code setId()} avant une ecriture — un
 * identifiant deja pose ferait emettre un {@code UPDATE} pour une ligne jamais
 * inseree, {@code save()} serait sans effet (le defaut [[update-sans-modifying]]).
 *
 * <p>Les horodatages ne sont pas annotes ({@code @CreatedDate} exige
 * {@code @EnableR2dbcAuditing}, donc l'auto-configuration que les tests excluent) :
 * {@link #preparerAvantEcriture()} les pose, appelee par {@code R2dbcAuditingConfig}.
 */
@Getter
@Setter
public abstract class BaseEntity {

    @Id
    private UUID id;

    @Column("created_at")
    private LocalDateTime createdAt;

    @Column("updated_at")
    private LocalDateTime updatedAt;

    /**
     * Met a jour les horodatages d'audit avant ecriture. N'assigne PAS
     * l'identifiant : voir la javadoc de la classe.
     */
    public void preparerAvantEcriture() {
        LocalDateTime maintenant = LocalDateTime.now();
        if (createdAt == null) {
            createdAt = maintenant;
        }
        updatedAt = maintenant;
    }
}
