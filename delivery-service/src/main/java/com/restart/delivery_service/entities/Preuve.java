package com.restart.delivery_service.entities;

import com.restart.delivery_service.enums.TypePreuve;
import lombok.Getter;
import lombok.Setter;
import org.springframework.data.relational.core.mapping.Column;
import org.springframework.data.relational.core.mapping.Table;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Une preuve de remise.
 *
 * <h2>Le code n'est jamais stocké en clair</h2>
 *
 * Seule son empreinte SHA-256 ({@code codeHash}) est conservée : à la remise, le
 * livreur saisit le code reçu par l'acheteur, on compare les empreintes. Le code
 * part à l'acheteur via notification-service, jamais écrit en base. Le GPS ne
 * figure pas ici : une position n'atteste pas la remise.
 */
@Getter
@Setter
@Table("preuve")
public class Preuve extends BaseEntity {

    @Column("delivery_id")
    private UUID deliveryId;

    private TypePreuve type;

    /** Empreinte SHA-256 (hex) de l'OTP. Nullable pour une preuve PHOTO. */
    @Column("code_hash")
    private String codeHash;

    /** Référence média signée (photo du colis remis). Nullable. */
    @Column("media_ref")
    private String mediaRef;

    /** Nombre de tentatives de saisie, pour plafonner le forçage. */
    private Integer tentatives = 0;

    private Boolean validee = false;

    @Column("validee_le")
    private LocalDateTime valideeLe;

    /** Échéance de l'OTP (nullable pour une PHOTO). */
    @Column("expire_le")
    private LocalDateTime expireLe;
}
