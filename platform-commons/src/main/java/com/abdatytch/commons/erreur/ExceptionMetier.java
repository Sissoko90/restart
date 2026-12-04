package com.abdatytch.commons.erreur;

/**
 * Exception métier portant un {@link CodeErreur}.
 *
 * <p>Base commune pour les refus applicatifs d'un service. Elle interpole les
 * gabarits positionnels ({@code {0}}, {@code {1}}…) du message AU JET, de sorte
 * que le gestionnaire d'exceptions n'a plus qu'à lire un message déjà prêt.
 *
 * <p>Il n'y a VOLONTAIREMENT pas de constructeur « message libre sans code » :
 * une exception métier porte toujours un code (sinon le client reçoit un refus
 * sans contrat, et le handler risque un NPE en lisant le code). Le code est la
 * seule information que le client peut tester.
 */
public class ExceptionMetier extends RuntimeException {

    private final transient CodeErreur codeErreur;
    private final transient Object[] args;

    public ExceptionMetier(CodeErreur codeErreur, Object... args) {
        super(interpoler(exigerCode(codeErreur).messageParDefaut(), args));
        this.codeErreur = codeErreur;
        this.args = args != null ? args.clone() : new Object[0];
    }

    public ExceptionMetier(CodeErreur codeErreur, Throwable cause, Object... args) {
        super(interpoler(exigerCode(codeErreur).messageParDefaut(), args), cause);
        this.codeErreur = codeErreur;
        this.args = args != null ? args.clone() : new Object[0];
    }

    public CodeErreur getCodeErreur() {
        return codeErreur;
    }

    public Object[] getArgs() {
        return args.clone();
    }

    private static CodeErreur exigerCode(CodeErreur codeErreur) {
        if (codeErreur == null) {
            throw new IllegalArgumentException("ExceptionMetier exige un CodeErreur non nul.");
        }
        return codeErreur;
    }

    /**
     * Remplace {@code {0}}, {@code {1}}… par les arguments, dans l'ordre.
     *
     * <p>Remplacement positionnel maison (pas de {@code MessageFormat}, qui
     * traite {@code '} et {@code {} de façon surprenante). Sans argument, le
     * message brut est renvoyé tel quel — un gabarit {@code {0}} non interpolé
     * ne doit jamais atteindre le client, donc un code à gabarit se lève
     * toujours AVEC ses arguments.
     */
    public static String interpoler(String modele, Object... args) {
        if (modele == null || args == null || args.length == 0) {
            return modele;
        }
        String resultat = modele;
        for (int i = 0; i < args.length; i++) {
            resultat = resultat.replace("{" + i + "}", String.valueOf(args[i]));
        }
        return resultat;
    }
}
