package com.restart.delivery_service.enums;

/**
 * La nature d'une preuve de remise.
 *
 * <p>Le GPS n'est JAMAIS une preuve certaine : une position se falsifie et
 * n'atteste pas la remise au bon destinataire. La preuve de référence est l'OTP
 * (code à usage unique envoyé à l'acheteur, vérifié par son empreinte SHA-256) ;
 * la photo est un complément optionnel (référence média signée).
 */
public enum TypePreuve {

    /** Code à usage unique remis à l'acheteur, vérifié par empreinte SHA-256. */
    OTP,

    /** Photo du colis remis (référence média signée), complément non suffisant seul. */
    PHOTO,

    /** Signature manuscrite capturée (futur). */
    SIGNATURE
}
