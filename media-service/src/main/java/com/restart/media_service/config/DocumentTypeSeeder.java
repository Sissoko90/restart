package com.restart.media_service.config;

import com.restart.media_service.entity.DocumentRoleRequirement;
import com.restart.media_service.entity.DocumentTypeConfig;
import com.restart.media_service.enums.DocumentCategory;
import com.restart.media_service.enums.UserRole;
import com.restart.media_service.repository.DocumentRoleRequirementRepository;
import com.restart.media_service.repository.DocumentTypeConfigRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import java.util.Arrays;
import java.util.List;

/**
 * Initialise les types de documents et leurs affectations aux rôles au démarrage
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DocumentTypeSeeder implements CommandLineRunner {
    
    private final DocumentTypeConfigRepository documentTypeConfigRepository;
    private final DocumentRoleRequirementRepository roleRequirementRepository;
    
    @Override
    public void run(String... args) {
        log.info("Starting document types seeding...");
        
        seedDocumentTypes()
            .then(seedRoleAssignments())
            .then(reconcilierExigencesVendeur())
            .doOnSuccess(v -> log.info("Document types seeding completed"))
            .doOnError(e -> log.error("Error seeding document types: {}", e.getMessage()))
            .subscribe();
    }

    /**
     * Force RCCM et NIF à OBLIGATOIRES pour MERCHANT, même sur une base déjà
     * semée (le seeding n'insère que l'absent, il ne met jamais à jour). Sans
     * cela, une base existante garderait l'ancien {@code mandatory=false} et le
     * blocage d'ouverture de boutique ne verrait aucune pièce exigée.
     */
    private Mono<Void> reconcilierExigencesVendeur() {
        return Flux.just("RCCM", "NIF")
            .flatMap(code -> roleRequirementRepository
                .findByDocumentTypeCodeAndUserRole(code, UserRole.MERCHANT)
                .flatMap(req -> {
                    if (Boolean.TRUE.equals(req.getMandatory()) && Boolean.TRUE.equals(req.getIsActive())) {
                        return Mono.empty();
                    }
                    req.setMandatory(true);
                    req.setIsActive(true);
                    return roleRequirementRepository.save(req)
                        .doOnSuccess(s -> log.info("Exigence vendeur: {} MERCHANT marqué obligatoire", code))
                        .then();
                }))
            .then();
    }
    
    private Mono<Void> seedDocumentTypes() {
        return Flux.fromIterable(getInitialDocumentTypes())
            .flatMap(docType -> 
                documentTypeConfigRepository.findByCode(docType.getCode())
                    .switchIfEmpty(documentTypeConfigRepository.save(docType)
                        .doOnSuccess(saved -> log.info("Created document type: {}", saved.getCode())))
                    .then()
            )
            .then();
    }
    
    private Mono<Void> seedRoleAssignments() {
        return Flux.fromIterable(getInitialRoleAssignments())
            .flatMap(assignment -> 
                roleRequirementRepository.existsByDocumentTypeCodeAndUserRole(
                    assignment.getDocumentTypeCode(), 
                    assignment.getUserRole()
                )
                .flatMap(exists -> {
                    if (!exists) {
                        return roleRequirementRepository.save(assignment)
                            .doOnSuccess(saved -> log.info("Assigned {} to {} (mandatory: {})", 
                                saved.getDocumentTypeCode(), 
                                saved.getUserRole(), 
                                saved.getMandatory()))
                            .then();
                    }
                    return Mono.empty();
                })
            )
            .then();
    }
    
    // Package-private pour que le garde-fou de securite puisse la lire : voir
    // TypesSignablesTest. Aucune autre portee n'y accede.
    List<DocumentTypeConfig> getInitialDocumentTypes() {
        return Arrays.asList(
            // Documents d'identité
            createDocType("NATIONAL_ID", "Pièce d'identité nationale", DocumentCategory.IDENTITY, 
                true, true, false, null, null, 5),
            
            createDocType("CRIMINAL_RECORD", "Casier judiciaire", DocumentCategory.JUDICIAL, 
                false, false, false, null, null, 0),
            
            createDocType("RESIDENCE_CERTIFICATE", "Certificat de résidence", DocumentCategory.RESIDENCE, 
                false, false, false, null, null, 1),
            
            // Documents pour conducteurs
            createDocType("DRIVER_LICENSE", "Permis de conduire", DocumentCategory.VEHICLE, 
                true, true, true, 
                Arrays.asList("A", "B", "C", "D", "E", "F"),
                Arrays.asList("A", "B"), 5),
            
            // Documents professionnels - Pharmacy
            createDocType("PHARMACY_LICENSE", "Licence d'exploitation pharmacie", DocumentCategory.PROFESSIONAL, 
                true, true, false, null, null, 5),
            
            createDocType("PHARMACIST_DIPLOMA", "Diplôme de pharmacien", DocumentCategory.PROFESSIONAL, 
                false, false, false, null, null, 0),
            
            createDocType("PHARMACY_INSURANCE", "Assurance professionnelle pharmacie", DocumentCategory.PROFESSIONAL, 
                false, true, false, null, null, 1),
            
            createDocType("PHARMACY_APPROVAL", "Agrément pharmacie", DocumentCategory.PROFESSIONAL, 
                false, true, false, null, null, 5),
            
            // Documents business
            createDocType("RCCM", "RCCM (Registre de Commerce)", DocumentCategory.BUSINESS, 
                true, false, false, null, null, 0),
            
            createDocType("NIF", "NIF (Numéro d'Identification Fiscale)", DocumentCategory.BUSINESS, 
                true, false, false, null, null, 0),
            
            // Documents restaurant
            createDocType("RESTAURANT_HEALTH_LICENSE", "Licence sanitaire restaurant", DocumentCategory.PROFESSIONAL, 
                false, true, false, null, null, 1),
            
            createDocType("FIRE_SAFETY_CERTIFICATE", "Certificat sécurité incendie", DocumentCategory.PROFESSIONAL, 
                false, true, false, null, null, 1),
            
            createDocType("FOOD_HANDLING_CERTIFICATE", "Certificat manipulation aliments", DocumentCategory.PROFESSIONAL, 
                false, true, false, null, null, 2),
            
            // Documents supermarché
            createDocType("SUPERMARKET_LICENSE", "Licence commerce supermarché", DocumentCategory.BUSINESS, 
                false, true, false, null, null, 5),
            
            createDocType("HEALTH_PERMIT", "Permis sanitaire", DocumentCategory.PROFESSIONAL, 
                false, true, false, null, null, 1),
            
            // Documents généraux
            createDocType("CV", "Curriculum Vitae", DocumentCategory.OTHER,
                false, false, false, null, null, 0),

            createDocType("OTHER_DOCUMENT", "Autre document", DocumentCategory.OTHER,
                false, false, false, null, null, 0),

            // ================================================================
            // Photo de produit : le SEUL type signable sans proprietaire
            // ================================================================
            // Ce type manquait, et toute la chaine l'attendait : la table
            // produit_photo de market-service stocke des document_id, son
            // ClientMedia les resout par POST /internal/media/liens, et ce
            // resolveur ne sert QUE les types signables sans proprietaire.
            // Aucun type ne l'etait, si bien qu'une photo de produit deposee
            // n'aurait jamais pu etre affichee a un acheteur — mesure sur le
            // Mongo en marche : 29 types, PHOTO_PRODUIT absent. L'alerte
            // PhotosDeProduitNonSignees le nomme deja comme l'etat attendu.
            //
            // Decision de securite ASSUMEE : une photo de produit est publique.
            // signableSansProprietaire=true accorde le droit de signer un lien
            // pour un tiers — ce qui est juste ici et interdit pour un RCCM ou
            // une piece d'identite. Le binaire passe malgre tout l'analyse
            // antivirus et qualite comme tout depot.
            //
            // AUCUNE affectation de role : resoudreContreLeRole traite un type
            // sans affectation comme UNIVERSEL, deposable par tout compte
            // authentifie. C'est voulu — "vendeur" n'est pas un role (c'est
            // avoir une boutique approuvee), le deposant est donc un USER, et
            // c'est market-service qui verifie que la photo est rattachee a un
            // produit DONT IL EST PROPRIETAIRE (mien(authUserId, produitId)).
            //
            // Images uniquement, pas de PDF : une fiche produit n'affiche pas
            // un document. Fabrique dediee : createDocType ne sait ni poser le
            // drapeau signable ni restreindre les types MIME.
            createPhotoProduitType(),

            // ================================================================
            // Logo et couverture de boutique : mêmes propriétés qu'une photo de
            // produit — des IMAGES PUBLIQUES, signables sans propriétaire, sans
            // affectation de rôle (universelles, déposables par tout compte
            // authentifié). market-service y stocke un document_id dans la
            // boutique et les sert comme les photos de produit. La vitrine d'une
            // boutique montre son logo à un visiteur : signableSansProprietaire
            // est donc juste ici, comme pour la photo de produit, et interdit
            // pour un RCCM ou une pièce d'identité.
            createImagePubliqueType("LOGO_BOUTIQUE", "Logo de boutique"),
            createImagePubliqueType("COUVERTURE_BOUTIQUE", "Couverture de boutique"),

            // Image d'une catégorie du catalogue : même nature publique qu'un
            // logo de boutique. La vitrine l'affiche en vignette dans « Explorer
            // par rayon » à tout visiteur, donc signable sans propriétaire.
            // market-service y stocke un document_id sur la catégorie.
            createImagePubliqueType("IMAGE_CATEGORIE", "Image de catégorie"),

            // Affiches de la galerie « signature » d'une boutique : même nature
            // publique qu'un logo de boutique. La vitrine les montre à tout
            // visiteur, donc signable sans propriétaire. market-service stocke
            // les document_id dans boutique_image.
            createImagePubliqueType("IMAGE_BOUTIQUE", "Image de boutique"),

            // ================================================================
            // Types versés depuis l'ancienne énumération `DocumentType`
            // ================================================================
            // Les deux catalogues ne contenaient PAS les mêmes types : 25 dans
            // l'énumération, 17 ici, et seulement 5 codes communs. Comme un
            // envoi exigeait le code dans les deux, 5 types étaient
            // téléversables — un supermarché n'en avait aucun.
            //
            // Ces 12 entrées sont celles que seule l'énumération portait. Leurs
            // doublons renommés ne sont PAS repris : `NATIONAL_ID_CARD`,
            // `MERCHANT_RCCM`, `MERCHANT_NIF`, `RESTAURANT_FIRE_SAFETY`,
            // `FOOD_HANDLER_CERTIFICATE`, `SUPERMARKET_COMMERCE_LICENSE`,
            // `SUPERMARKET_HEALTH_PERMIT` et `OTHER` désignent les mêmes
            // documents que `NATIONAL_ID`, `RCCM`, `NIF`,
            // `FIRE_SAFETY_CERTIFICATE`, `FOOD_HANDLING_CERTIFICATE`,
            // `SUPERMARKET_LICENSE`, `HEALTH_PERMIT` et `OTHER_DOCUMENT`
            // ci-dessus. Les codes d'ici gagnent, parce que ce sont eux que
            // référencent les affectations de rôles.
            //
            // Libellés et durées de validité viennent de l'énumération. Les
            // trois indicateurs `requires*` sont posés à `false` : l'énumération
            // n'en disait rien, et exiger un champ de plus bloquerait un envoi.
            // L'API d'administration permet de les resserrer — c'est son objet.

            createDocType("PASSPORT", "Passeport", DocumentCategory.IDENTITY,
                false, false, false, null, null, 10),

            createDocType("BIRTH_CERTIFICATE", "Acte de naissance", DocumentCategory.IDENTITY,
                false, false, false, null, null, 0),

            createDocType("VEHICLE_INSURANCE", "Assurance véhicule", DocumentCategory.VEHICLE,
                false, false, false, null, null, 1),

            createDocType("VEHICLE_REGISTRATION", "Carte grise", DocumentCategory.VEHICLE,
                false, false, false, null, null, 5),

            createDocType("DRIVER_MEDICAL_CERTIFICATE", "Certificat médical conducteur",
                DocumentCategory.PROFESSIONAL, false, false, false, null, null, 1),

            createDocType("MERCHANT_PATENT", "Patente commerciale", DocumentCategory.BUSINESS,
                false, false, false, null, null, 1),

            createDocType("MERCHANT_BUSINESS_PLAN", "Plan d'affaires", DocumentCategory.BUSINESS,
                false, false, false, null, null, 0),

            createDocType("DISPATCHER_EMPLOYMENT_CONTRACT", "Contrat de travail répartiteur",
                DocumentCategory.PROFESSIONAL, false, false, false, null, null, 0),

            createDocType("DISPATCHER_BACKGROUND_CHECK", "Vérification antécédents",
                DocumentCategory.JUDICIAL, false, false, false, null, null, 0),

            createDocType("PROOF_OF_ADDRESS", "Justificatif de domicile",
                DocumentCategory.RESIDENCE, false, false, false, null, null, 0),

            createDocType("BANK_STATEMENT", "Relevé bancaire", DocumentCategory.BUSINESS,
                false, false, false, null, null, 0),

            createDocType("TAX_CLEARANCE", "Quitus fiscal", DocumentCategory.BUSINESS,
                false, false, false, null, null, 0),

            // ================================================================
            // FLOTTE SanKadi (delivery-service) — livreurs et véhicules gérés
            // par l'admin. Ces entités N'ONT PAS de compte (authUserId nullable) :
            // c'est l'ADMIN qui dépose la pièce. Ces types sont donc laissés
            // UNIVERSELS (aucune affectation de rôle dans getInitialRoleAssignments),
            // ce qui — par la règle « un type sans affectation active est universel »
            // de DocumentTypeValidationService — autorise tout compte authentifié,
            // dont l'admin, à les déposer. delivery stocke le documentId retourné
            // dans une colonne dédiée (photo_profil/photo_ref, *_ref) ; le NUMÉRO
            // de la pièce, lui, reste sur l'entité de flotte. Non signables : ce
            // sont des pièces internes, lues via le téléchargement admin, jamais
            // par un lien public (contrairement aux images de vitrine).
            createDocType("PHOTO_LIVREUR", "Photo de livreur", DocumentCategory.PROFESSIONAL,
                false, false, false, null, null, 0),
            createDocType("PHOTO_VEHICULE", "Photo de véhicule", DocumentCategory.VEHICLE,
                false, false, false, null, null, 0),
            createDocType("CARTE_GRISE", "Carte grise (flotte)", DocumentCategory.VEHICLE,
                false, false, false, null, null, 0),
            createDocType("VIGNETTE", "Vignette (flotte)", DocumentCategory.VEHICLE,
                false, false, false, null, null, 0),
            createDocType("STATIONNEMENT", "Autorisation de stationnement", DocumentCategory.VEHICLE,
                false, false, false, null, null, 0),
            createDocType("PIECE_LIVREUR", "Pièce d'identité (livreur flotte)", DocumentCategory.IDENTITY,
                false, false, false, null, null, 0),
            createDocType("PERMIS_LIVREUR", "Permis de conduire (livreur flotte)", DocumentCategory.PROFESSIONAL,
                false, false, false, null, null, 0)
        );
    }
    
    private List<DocumentRoleRequirement> getInitialRoleAssignments() {
        return Arrays.asList(
            // DRIVER - Documents obligatoires
            createAssignment("NATIONAL_ID", UserRole.DRIVER, true, 1),
            createAssignment("DRIVER_LICENSE", UserRole.DRIVER, true, 2),
            
            // DRIVER - Documents optionnels
            createAssignment("CRIMINAL_RECORD", UserRole.DRIVER, false, 3),
            createAssignment("RESIDENCE_CERTIFICATE", UserRole.DRIVER, false, 4),
            
            // DELIVERY - Documents obligatoires
            createAssignment("NATIONAL_ID", UserRole.DELIVERY, true, 1),
            
            // DELIVERY - Documents optionnels
            createAssignment("CRIMINAL_RECORD", UserRole.DELIVERY, false, 2),
            createAssignment("DRIVER_LICENSE", UserRole.DELIVERY, false, 3),
            createAssignment("RESIDENCE_CERTIFICATE", UserRole.DELIVERY, false, 4),
            
            // PHARMACY - Tous optionnels
            createAssignment("PHARMACY_LICENSE", UserRole.PHARMACY, false, 1),
            createAssignment("PHARMACIST_DIPLOMA", UserRole.PHARMACY, false, 2),
            createAssignment("PHARMACY_INSURANCE", UserRole.PHARMACY, false, 3),
            createAssignment("RCCM", UserRole.PHARMACY, false, 4),
            createAssignment("NIF", UserRole.PHARMACY, false, 5),
            createAssignment("PHARMACY_APPROVAL", UserRole.PHARMACY, false, 6),
            
            // RESTAURANT - Tous optionnels
            createAssignment("RESTAURANT_HEALTH_LICENSE", UserRole.RESTAURANT, false, 1),
            createAssignment("FIRE_SAFETY_CERTIFICATE", UserRole.RESTAURANT, false, 2),
            createAssignment("FOOD_HANDLING_CERTIFICATE", UserRole.RESTAURANT, false, 3),
            createAssignment("RCCM", UserRole.RESTAURANT, false, 4),
            createAssignment("NIF", UserRole.RESTAURANT, false, 5),
            
            // SUPERMARKET - Tous optionnels
            createAssignment("SUPERMARKET_LICENSE", UserRole.SUPERMARKET, false, 1),
            createAssignment("HEALTH_PERMIT", UserRole.SUPERMARKET, false, 2),
            createAssignment("RCCM", UserRole.SUPERMARKET, false, 3),
            createAssignment("NIF", UserRole.SUPERMARKET, false, 4),

            // ================================================================
            // Affectations des types versés depuis l'énumération
            // ================================================================
            // Le PERIMETRE de rôle est repris de l'énumération — qui pouvait
            // fournir quoi — mais PAS son caractère obligatoire. Tout est posé
            // à `false`, délibérément.
            //
            // L'énumération marquait assurance, carte grise, patente et contrat
            // de travail comme obligatoires. Les importer tels quels ajouterait
            // d'un coup des documents exigés qui ne l'étaient pas en base, et
            // bloquerait en pleine inscription des personnes qui n'en ont jamais
            // entendu parler. Rendre un document obligatoire est une décision
            // metier ; elle se prend maintenant par
            // PUT /admin/document-types/{code}/roles/{role}.
            //
            // MERCHANT et DISPATCHER n'avaient AUCUNE affectation : ces deux
            // rôles s'entendaient dire qu'ils n'avaient aucun document à
            // fournir. Ils en voient desormais la liste, sans contrainte.

            // DRIVER et DELIVERY - véhicule
            createAssignment("VEHICLE_INSURANCE", UserRole.DRIVER, false, 5),
            createAssignment("VEHICLE_REGISTRATION", UserRole.DRIVER, false, 6),
            createAssignment("DRIVER_MEDICAL_CERTIFICATE", UserRole.DRIVER, false, 7),
            createAssignment("VEHICLE_INSURANCE", UserRole.DELIVERY, false, 5),
            createAssignment("VEHICLE_REGISTRATION", UserRole.DELIVERY, false, 6),
            createAssignment("DRIVER_MEDICAL_CERTIFICATE", UserRole.DELIVERY, false, 7),

            // MERCHANT - premier jeu d'affectations de ce rôle
            // RCCM et NIF sont OBLIGATOIRES pour devenir vendeur : l'ouverture
            // d'une boutique les exige (voir statutVendeur + blocage market).
            // Marquer d'autres pièces obligatoires ici les ajoute automatiquement
            // aux pièces à fournir, sans changer de code.
            createAssignment("RCCM", UserRole.MERCHANT, true, 1),
            createAssignment("NIF", UserRole.MERCHANT, true, 2),
            createAssignment("MERCHANT_PATENT", UserRole.MERCHANT, false, 3),
            createAssignment("MERCHANT_BUSINESS_PLAN", UserRole.MERCHANT, false, 4),

            // RESTAURANT - la patente, que l'énumération lui rattachait aussi
            createAssignment("MERCHANT_PATENT", UserRole.RESTAURANT, false, 6),

            // DISPATCHER - premier jeu d'affectations de ce rôle
            createAssignment("DISPATCHER_EMPLOYMENT_CONTRACT", UserRole.DISPATCHER, false, 1),
            createAssignment("DISPATCHER_BACKGROUND_CHECK", UserRole.DISPATCHER, false, 2),

            // ============================================================
            // USER : RCCM ET NIF, OPTIONNELS — C'EST LE DOSSIER QUI DONNE
            //        LE RÔLE, PAS L'INVERSE
            // ============================================================
            //
            // Constat du 2026-11-16, mesuré en base : RCCM et NIF n'étaient
            // affectés qu'à MERCHANT, PHARMACY, RESTAURANT et SUPERMARKET, et
            // un compte USER n'avait AUCUNE exigence.
            //
            // Or {@code /media/requirements} ne propose à un compte que les
            // types attendus pour SON rôle. Un futur commerçant est un USER :
            // il ne pouvait donc déposer ni son registre du commerce ni son
            // identifiant fiscal, et le dossier de boutique était impossible à
            // compléter. Le rôle MERCHANT, lui, n'arrive qu'APRÈS l'approbation
            // du dossier — soit après le dépôt. Un cercle fermé.
            //
            // POURQUOI OPTIONNEL, ET JAMAIS OBLIGATOIRE
            //
            // Un client ordinaire n'a aucune raison de fournir un registre du
            // commerce. Les marquer obligatoires rendrait son dossier
            // perpétuellement incomplet et ferait baisser son taux
            // d'achèvement sans qu'il puisse rien y faire.
            //
            // Optionnel veut dire « vous pouvez le fournir » : c'est
            // exactement ce qu'on veut dire à quelqu'un qui envisage d'ouvrir
            // une boutique. L'écran de dossier de boutique les présente comme
            // attendus dans SON contexte ; l'espace personnel les laisse de
            // côté, étant optionnels et de catégorie BUSINESS.
            //
            // Ordre d'affichage 90 et 91 : volontairement au-delà des documents
            // d'identité, pour qu'ils n'apparaissent pas en tête de la liste
            // d'un compte qui ne vend pas.
            createAssignment("RCCM", UserRole.USER, false, 90),
            createAssignment("NIF", UserRole.USER, false, 91)
        );
    }
    
    /**
     * Le type « photo de produit » : le seul signable sans proprietaire.
     *
     * <p>A part, parce qu'il differe de tous les autres sur trois points que
     * {@link #createDocType} ne sait pas exprimer : il est signable pour un
     * tiers, il n'accepte que des images, et il n'a aucune affectation de role
     * (il est universel). Voir le commentaire a son point d'insertion.
     */
    private DocumentTypeConfig createPhotoProduitType() {
        DocumentTypeConfig config = DocumentTypeConfig.builder()
            .code("PHOTO_PRODUIT")
            .displayName("Photo de produit")
            .category(DocumentCategory.OTHER)
            .requiresNumber(false)
            .requiresExpirationDate(false)
            .requiresCategory(false)
            .defaultValidityYears(0)
            .acceptedMimeTypes(Arrays.asList("image/jpeg", "image/png", "image/jpg", "image/webp"))
            .maxFileSizeMB(10)
            .isActive(true)
            .signableSansProprietaire(true)
            .build();
        config.setCreatedBy("SYSTEM");
        return config;
    }

    /**
     * Une image PUBLIQUE de la vitrine (logo/couverture de boutique, image de
     * categorie). Comme la photo de produit : signable sans proprietaire, images
     * seules, aucune affectation de role. Factorise ces codes pour qu'ils ne
     * divergent pas.
     */
    private DocumentTypeConfig createImagePubliqueType(String code, String displayName) {
        DocumentTypeConfig config = DocumentTypeConfig.builder()
            .code(code)
            .displayName(displayName)
            .category(DocumentCategory.OTHER)
            .requiresNumber(false)
            .requiresExpirationDate(false)
            .requiresCategory(false)
            .defaultValidityYears(0)
            .acceptedMimeTypes(Arrays.asList("image/jpeg", "image/png", "image/jpg", "image/webp"))
            .maxFileSizeMB(10)
            .isActive(true)
            .signableSansProprietaire(true)
            .build();
        config.setCreatedBy("SYSTEM");
        return config;
    }

    private DocumentTypeConfig createDocType(String code, String displayName, DocumentCategory category,
                                            boolean requiresNumber, boolean requiresExpiration, 
                                            boolean requiresCategory, List<String> availableCategories,
                                            List<String> categoriesWithoutExpiration, int validityYears) {
        
        DocumentTypeConfig config = DocumentTypeConfig.builder()
            .code(code)
            .displayName(displayName)
            .category(category)
            .requiresNumber(requiresNumber)
            .requiresExpirationDate(requiresExpiration)
            .requiresCategory(requiresCategory)
            .availableCategories(availableCategories)
            .categoriesWithoutExpiration(categoriesWithoutExpiration)
            .defaultValidityYears(validityYears)
            .acceptedMimeTypes(Arrays.asList("image/jpeg", "image/png", "image/jpg", "image/webp", "application/pdf"))
            .maxFileSizeMB(10)
            .isActive(true)
            .build();
        
        config.setCreatedBy("SYSTEM");
        return config;
    }
    
    private DocumentRoleRequirement createAssignment(String documentTypeCode, UserRole userRole, 
                                                     boolean mandatory, int displayOrder) {
        DocumentRoleRequirement assignment = DocumentRoleRequirement.builder()
            .documentTypeCode(documentTypeCode)
            .userRole(userRole)
            .mandatory(mandatory)
            .displayOrder(displayOrder)
            .isActive(true)
            .build();
        
        assignment.setCreatedBy("SYSTEM");
        return assignment;
    }
}
