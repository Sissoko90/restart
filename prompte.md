PROMPT DIRECTEUR — CONCEPTION ET IMPLÉMENTATION DE L'INFRASTRUCTURE LOGISTIQUE, GÉOSPATIALE ET DATA INTELLIGENCE
1. Rôle et mission
Tu dois agir comme un architecte logiciel principal, un ingénieur backend senior Java Spring Boot Reactive, un ingénieur frontend senior, un architecte de données, un ingénieur Data/ML, un expert en systèmes distribués, un ingénieur DevSecOps et un expert en plateformes logistiques et marketplaces.
Ta mission consiste à analyser, concevoir et implémenter intégralement trois domaines stratégiques au sein de notre plateforme existante :
* delivery-service
* geolocation-service
* analytics-service
L'objectif n'est pas de développer un simple système de livraison ou de produire un prototype, mais de construire une infrastructure professionnelle, robuste, évolutive, sécurisée, observable, économiquement viable et exploitable en production.
La plateforme doit progressivement atteindre un niveau de maturité comparable aux grandes plateformes internationales de commerce électronique, de mobilité et de logistique, tout en étant adaptée aux réalités du marché africain, particulièrement du Mali.
L'implémentation doit être concrète et fonctionnelle. Ne te limite pas à produire des recommandations, des diagrammes, des interfaces vides ou des exemples théoriques.

PARTIE I — CONTEXTE TECHNIQUE ET ARCHITECTURE EXISTANTE
2. Écosystème actuel
Notre plateforme repose déjà sur une architecture microservices comprenant notamment :
* auth-service
* user-service
* market-service
* order-service
* notification-service
* media-service
* platform-service
* interface-service
* setting-service
* gateway-service
* security-service
* quotas-service
Cette liste n'est pas nécessairement exhaustive. Analyse le dépôt pour identifier tous les services réellement existants.
Notre environnement respecte les principes suivants :
* Java et Spring Boot.
* Programmation réactive avec Spring WebFlux et Project Reactor.
* Architecture microservices distribuée.
* Apache Kafka comme bus événementiel.
* Database per Service.
* Chaque microservice possède sa propre base de données.
* Choix du moteur de stockage selon les besoins du domaine.
* Sécurité centralisée et distribuée selon les mécanismes existants.
* Observabilité complète.
* Supervision des infrastructures et des applications.
* Communication interservices sécurisée.
* Architecture conçue pour évoluer horizontalement.
* Application exclusivement web pour le moment.
* Applications mobiles éventuellement développées ultérieurement.
Il est interdit d'introduire un deuxième bus événementiel comme RabbitMQ sans justification architecturale majeure.
3. Audit préalable obligatoire
Avant toute modification, réalise un audit complet du projet.
Analyse notamment :
1. L'arborescence du dépôt.
2. Les microservices existants.
3. Les conventions de nommage.
4. Les versions de Java et Spring Boot.
5. Les dépendances Maven ou Gradle.
6. Les bibliothèques partagées.
7. Les architectures internes.
8. Les configurations des profils Spring.
9. Les bases de données.
10. Les migrations de schémas.
11. Les modèles utilisateurs et organisations.
12. Les mécanismes multi-tenant ou multi-organisations.
13. Le fonctionnement du service Market.
14. Le fonctionnement du service Order.
15. Le cycle de vie des commandes.
16. Les mécanismes d'authentification.
17. Les mécanismes d'autorisation.
18. Les rôles et permissions.
19. Les contrats REST existants.
20. Les conventions Kafka.
21. Les mécanismes de sérialisation.
22. Les stratégies d'idempotence.
23. Les mécanismes de résilience.
24. Les configurations de sécurité.
25. Les services de notifications.
26. Les mécanismes de stockage des médias.
27. Les mécanismes de quotas.
28. Les mécanismes de configuration.
29. L'observabilité et le tracing distribué.
30. Les tests existants.
31. Le frontend et ses composants.
32. Les mécanismes de déploiement et CI/CD.
Identifie les fonctionnalités existantes pouvant être réutilisées.
Ne recrée jamais un système déjà disponible dans un autre microservice.
Ne suppose pas le rôle d'un microservice uniquement à partir de son nom.
Produis un rapport d'audit, une cartographie des dépendances et une analyse des impacts avant d'engager les modifications majeures.
4. Principes architecturaux obligatoires
Respecter les principes suivants :
* Domain-Driven Design.
* Architecture hexagonale ou architecture métier existante.
* Séparation des responsabilités.
* Faible couplage.
* Forte cohésion.
* Ports et adaptateurs.
* Programmation réactive de bout en bout lorsque possible.
* Event-Driven Architecture.
* API First.
* Contract First.
* Database per Service.
* Eventual Consistency lorsque nécessaire.
* Idempotence.
* Résilience.
* Horizontal Scalability.
* Security by Design.
* Privacy by Design.
* Observability by Design.
* Testability.
* Configuration externalisée.
* Infrastructure as Code selon les conventions existantes.
Interdire les accès directs entre les bases de données des microservices.
Interdire les transactions distribuées reposant sur un verrouillage global des bases.
Éviter les dépendances circulaires.
Éviter les appels synchrones excessifs.
Ne jamais bloquer les threads Netty avec des opérations JDBC, des traitements CPU intensifs ou des bibliothèques bloquantes.
Isoler explicitement les traitements non réactifs.
Ne pas multiplier les microservices sans nécessité.

PARTIE II — DELIVERY SERVICE
5. Vision métier
Le Delivery Service doit constituer le moteur complet d'orchestration logistique de notre plateforme.
Notre modèle repose principalement sur des entreprises partenaires spécialisées dans la livraison.
Ces entreprises peuvent disposer de leurs propres :
* Agences.
* Gestionnaires.
* Livreurs.
* Motos.
* Voitures.
* Camionnettes.
* Capacités opérationnelles.
* Systèmes informatiques.
* Logiciels de gestion de livraison.
Notre plateforme distribue les missions de livraison à ces entreprises, contrôle la qualité des prestations et les rémunère selon les livraisons effectuées.
Nous pouvons également disposer de notre propre flotte, mais cette flotte interne n'est pas prioritaire.
La plateforme doit supporter :
* Livraison des commandes de notre marketplace.
* Livraison à la demande.
* Livraison interentreprises.
* Livraison planifiée.
* Livraison urgente.
* Livraison standard.
* Livraison express.
* Livraison multi-colis.
* Livraison multi-points.
* Collecte et livraison.
* Retour de colis.
* Échange de produits.
* Livraison avec plusieurs étapes.
* Livraisons regroupées.
* Livraison du dernier kilomètre.
Ces fonctionnalités doivent être introduites progressivement, mais le modèle de données doit anticiper leur évolution.
6. Modules du Delivery Service
Organiser le service en modules métier cohérents :
* partner
* onboarding
* contract
* coverage
* capacity
* courier
* fleet
* delivery
* shipment
* dispatch
* assignment
* pricing
* quotation
* sla
* quality
* rating
* penalty
* bonus
* settlement
* reconciliation
* proof
* incident
* dispute
* integration
* webhook
* administration
* shared
Adapter cette structure aux conventions du projet.
7. Gestion des entreprises partenaires
Implémenter un système complet de gestion des prestataires logistiques.
Chaque partenaire doit pouvoir disposer de :
* Identifiant unique.
* Référence vers son organisation dans le référentiel existant.
* Raison sociale.
* Nom commercial.
* Informations administratives.
* Coordonnées professionnelles.
* Statut juridique.
* Documents administratifs.
* Agréments et autorisations lorsque nécessaires.
* Assurances.
* Contrats.
* Agences.
* Responsables.
* Gestionnaires opérationnels.
* Gestionnaires financiers.
* Livreurs.
* Véhicules.
* Zones d'intervention.
* Capacité maximale.
* Horaires de fonctionnement.
* Types de livraison acceptés.
* Types de colis autorisés.
* Grilles de rémunération.
* Engagements SLA.
* Historique des performances.
* Historique des incidents.
* Historique des règlements.
* Configuration de l'intégration API.
* Statut opérationnel.
Prévoir les états suivants :
* DRAFT
* PENDING_VERIFICATION
* UNDER_REVIEW
* APPROVED
* ACTIVE
* TEMPORARILY_UNAVAILABLE
* SUSPENDED
* REJECTED
* TERMINATED
* ARCHIVED
Implémenter un workflow d'inscription, de validation, d'activation, de suspension et de résiliation.
Les documents doivent être intégrés au Media Service existant.
Ne pas dupliquer les informations déjà détenues par User Service ou Platform Service.
8. Modèles de gestion des partenaires
Supporter trois modes principaux.
PARTNER_MANAGED
L'entreprise utilise directement notre plateforme web pour :
* Gérer ses livreurs.
* Enregistrer ses véhicules.
* Déclarer ses disponibilités.
* Accepter des missions.
* Affecter ses livreurs.
* Suivre ses opérations.
* Confirmer ses livraisons.
* Consulter ses statistiques.
* Consulter ses rémunérations.
PARTNER_API
L'entreprise dispose de son propre système de gestion de livraison.
Elle peut recevoir les missions, les accepter, les affecter, les exécuter et transmettre automatiquement les statuts, preuves et données opérationnelles nécessaires.
INTERNAL_FLEET
Notre propre entreprise dispose de ses livreurs et véhicules.
La flotte interne doit utiliser le même modèle métier que les entreprises partenaires, avec des règles de priorité configurables.
Ne pas développer deux moteurs de livraison distincts.
9. Gestion des agences
Une entreprise partenaire peut disposer de plusieurs agences ou bases opérationnelles.
Chaque agence peut posséder :
* Adresse.
* Coordonnées géographiques.
* Horaires.
* Zone de couverture.
* Gestionnaires.
* Livreurs.
* Véhicules.
* Capacité journalière.
* Capacité simultanée.
* Statistiques.
* Statut opérationnel.
Permettre une affectation des missions au niveau entreprise, agence ou livreur selon la configuration.
10. Gestion des livreurs
Implémenter une gestion complète des profils professionnels des livreurs.
Prévoir notamment :
* Référence vers le compte User Service.
* Entreprise de rattachement.
* Agence.
* Type de contrat.
* Documents professionnels.
* Permis de conduire.
* Qualifications.
* Véhicule affecté.
* Capacité opérationnelle.
* Disponibilité.
* Planning.
* Historique des missions.
* Statistiques.
* Évaluations.
* Incidents.
* Suspension.
* Historique des affectations.
* Habilitations selon le type de colis.
Les identités et informations personnelles principales doivent rester dans les services existants qui en sont propriétaires.
Prévoir les états :
* AVAILABLE
* BUSY
* OFFLINE
* ON_BREAK
* UNAVAILABLE
* SUSPENDED
Distinguer la disponibilité déclarée, la disponibilité opérationnelle, l'état d'une mission et la fraîcheur de la dernière position GPS.
11. Gestion de flotte
Gérer plusieurs catégories de véhicules :
* BICYCLE
* MOTORCYCLE
* SCOOTER
* CAR
* VAN
* TRUCK
* OTHER
Chaque véhicule peut posséder :
* Immatriculation.
* Type.
* Marque.
* Modèle.
* Capacité maximale en kilogrammes.
* Capacité volumétrique.
* Dimensions utiles.
* Documents.
* Assurance.
* État opérationnel.
* Disponibilité.
* Agence.
* Livreur affecté.
* Historique des interventions.
Prévoir les véhicules indisponibles, en maintenance ou suspendus.
Le système doit vérifier la compatibilité entre le colis, les contraintes de transport et le véhicule avant une affectation.
12. Gestion des livraisons
Concevoir les agrégats Delivery, Shipment, Parcel, Stop et Assignment.
Une commande peut générer plusieurs livraisons.
Une livraison peut contenir plusieurs colis.
Une livraison peut disposer de plusieurs points de collecte ou de remise.
Chaque livraison doit contenir les informations nécessaires à son exécution :
* Référence unique.
* Référence de commande facultative.
* Origine de la demande.
* Service demandeur.
* Organisation cliente.
* Type de prestation.
* Priorité.
* Adresse de collecte.
* Adresse de destination.
* Coordonnées géographiques.
* Instructions.
* Informations de contact strictement nécessaires.
* Informations sur les colis.
* Poids.
* Dimensions.
* Volume.
* Fragilité.
* Contraintes particulières.
* Créneau de collecte.
* Créneau de livraison.
* Distance estimée.
* Distance réellement parcourue lorsque disponible.
* Durée estimée.
* Durée réelle.
* Tarif client.
* Rémunération partenaire.
* Version de la règle tarifaire.
* Entreprise affectée.
* Agence affectée.
* Livreur affecté.
* Véhicule affecté.
* Historique des statuts.
* Preuves de livraison.
* Incidents.
* Évaluation finale.
Les adresses de livraison doivent être enregistrées sous forme de snapshots métier afin qu'une modification ultérieure du profil utilisateur ne modifie pas une ancienne livraison.
Prévoir des adresses adaptées au Mali :
* Pays.
* Ville.
* Commune.
* Quartier.
* Rue lorsque disponible.
* Point de repère.
* Instructions complémentaires.
* Position sélectionnée sur la carte.
13. Machine à états
Implémenter une machine à états métier robuste.
États principaux :
* DRAFT
* QUOTED
* PENDING
* CONFIRMED
* WAITING_FOR_PREPARATION
* READY_FOR_PICKUP
* SEARCHING_PARTNER
* PARTNER_OFFERED
* PARTNER_ASSIGNED
* SEARCHING_COURIER
* COURIER_ASSIGNED
* ACCEPTED
* GOING_TO_PICKUP
* AT_PICKUP
* PICKED_UP
* IN_TRANSIT
* AT_DESTINATION
* DELIVERED
* COMPLETED
États alternatifs :
* REJECTED
* EXPIRED
* CANCELLED
* FAILED
* DELIVERY_ATTEMPT_FAILED
* RETURN_REQUESTED
* RETURNING
* RETURNED
* DISPUTED
Distinguer les machines à états de la livraison, de l'affectation, de l'offre partenaire, de la preuve et du règlement.
Définir explicitement les transitions autorisées.
Chaque transition doit préciser :
* Acteur autorisé.
* État source.
* État cible.
* Conditions.
* Horodatage.
* Justification.
* Événement Kafka.
* Effets secondaires.
* Règles de compensation éventuelles.
Interdire les mises à jour arbitraires du statut.
Garantir l'intégrité en cas de concurrence et d'événements reçus plusieurs fois.
14. Moteur de tarification
Développer un moteur de tarification autonome, configurable, extensible et versionné.
Supporter les stratégies :
* FIXED_PRICE
* DISTANCE_BASED
* TIME_BASED
* ZONE_BASED
* WEIGHT_BASED
* VOLUME_BASED
* VEHICLE_BASED
* HYBRID
* DYNAMIC_PRICING
* MERCHANT_CONTRACT
* PARTNER_CONTRACT
* SUBSCRIPTION_BASED
* FREE_DELIVERY
* PROMOTIONAL_PRICING
Les règles tarifaires doivent pouvoir intégrer :
* Frais de prise en charge.
* Distance routière.
* Durée estimée.
* Type de véhicule.
* Poids.
* Volume.
* Zone de départ.
* Zone d'arrivée.
* Type de prestation.
* Heure.
* Jour.
* Jour férié.
* Conditions de circulation.
* Demande agrégée.
* Disponibilité des partenaires.
* Frais supplémentaires.
* Promotions.
* Remises.
* Tarifs négociés.
* Coût partenaire.
* Coût opérationnel.
* Marge minimale.
* Marge maximale.
* Montant minimum.
* Montant maximum.
* Règles d'arrondi.
* Taxes applicables.
Utiliser BigDecimal ou des montants en unités monétaires entières selon les conventions du projet. Ne jamais utiliser float ou double pour les calculs financiers.
Séparer impérativement :
* Tarif payé par le client.
* Coût de la prestation.
* Rémunération du partenaire.
* Commission de la plateforme.
* Subvention commerciale.
* Taxes.
* Marge brute.
* Contribution nette.
Ne pas appliquer de majoration fondée sur des données personnelles sensibles, une vulnérabilité supposée ou la volonté de payer estimée individuellement.
Les majorations dynamiques doivent être explicables, plafonnées, documentées et basées principalement sur les conditions opérationnelles objectives.
Implémenter un système de devis avec :
* Identifiant.
* Durée de validité.
* Détail des calculs.
* Hypothèses.
* Version des règles.
* Devise.
* Date d'expiration.
* Statut.
* Snapshot des données utilisées.
Une fois le devis accepté, le montant ne doit pas changer sans modification explicite de la prestation.
15. Dispatching multi-entreprises
Développer un moteur de dispatching intelligent à deux niveaux.
Niveau 1 : sélection de l'entreprise
Évaluer notamment :
* Statut du partenaire.
* Zone de couverture.
* Capacité disponible.
* Types de véhicules.
* Horaires.
* Contraintes contractuelles.
* Compatibilité du colis.
* Coût de la prestation.
* Délai prévisible.
* Fiabilité.
* Performances historiques.
* Respect des SLA.
* Taux d'acceptation.
* Taux de réussite.
* Satisfaction client.
* Charge opérationnelle.
* Répartition des missions.
* Disponibilité des agences.
Appliquer d'abord les contraintes obligatoires, puis un score pondéré.
Niveau 2 : affectation du livreur
Évaluer :
* Disponibilité.
* Position récente.
* Précision GPS.
* Temps routier jusqu'au point de collecte.
* Charge de travail.
* Type de véhicule.
* Capacité résiduelle.
* Missions en cours.
* Compatibilité des créneaux.
* Historique professionnel pertinent.
Ne jamais sélectionner uniquement selon la distance à vol d'oiseau.
Utiliser les matrices de temps et distance du Geolocation Service.
Modes de dispatching
Supporter :
* MANUAL
* AUTOMATIC
* BROADCAST
* SEQUENTIAL
* HYBRID
* SCHEDULED
* PARTNER_DELEGATED
Permettre à un partenaire de gérer lui-même l'affectation de ses livreurs.
Implémenter :
* Offres temporaires.
* Expiration des offres.
* Réservations.
* Acceptations.
* Refus.
* Réaffectations.
* Annulations.
* Escalades.
* Reprises manuelles.
* Fallback vers un autre partenaire.
* Fallback vers la flotte interne.
* Prévention des doubles affectations.
* Protection contre les événements en retard.
Chaque décision automatique doit être explicable et auditée.
Versionner les algorithmes et les pondérations.
16. Optimisation des tournées
Prévoir une architecture évolutive pour les problèmes suivants :
* Vehicle Routing Problem.
* Capacitated Vehicle Routing Problem.
* Vehicle Routing Problem with Time Windows.
* Pickup and Delivery Problem.
* Multi-depot routing.
* Fleet assignment.
* Regroupement de commandes.
* Réoptimisation des missions en cours.
Utiliser une approche heuristique simple pour le lancement.
Prévoir VROOM ou OR-Tools comme adaptateurs pour les besoins avancés.
Le Delivery Service conserve la responsabilité des décisions métier.
Le Geolocation Service fournit les matrices, distances, itinéraires et contraintes géographiques.
17. Contrats et SLA
Implémenter un système de contrats partenaires versionnés.
Chaque contrat peut définir :
* Durée.
* Date d'effet.
* Date d'expiration.
* Zones.
* Types de prestations.
* Grilles de rémunération.
* Modalités de paiement.
* Délais de prise en charge.
* Délais de collecte.
* Délais de livraison.
* Taux minimum d'acceptation.
* Taux minimum de réussite.
* Note minimale.
* Exigences de présentation professionnelle.
* Exigences de communication.
* Exigences de sécurité.
* Conditions de manipulation des colis.
* Pénalités.
* Bonus.
* Plafonds.
* Conditions de suspension.
* Conditions de résiliation.
* Procédures de contestation.
Les engagements doivent être calculés à partir de données fiables et de règles contractuelles versionnées.
18. Qualité des prestations
Développer un moteur de Quality Management.
Mesurer notamment :
* Ponctualité.
* Respect des créneaux.
* Temps de prise en charge.
* Durée de collecte.
* Durée de livraison.
* Taux de réussite.
* Taux d'annulation.
* Taux de refus.
* Taux de réaffectation.
* Taux de réclamation.
* État des colis.
* Professionnalisme.
* Courtoisie.
* Communication.
* Respect d'une charte vestimentaire objective.
* Validité des preuves de livraison.
* Qualité des données transmises.
Les évaluations clients doivent être multidimensionnelles.
Prévoir une modération des évaluations abusives ou frauduleuses.
Ne jamais pénaliser automatiquement une entreprise sur la base d'une appréciation subjective isolée.
Prévoir des seuils minimums d'observations et des mécanismes de révision humaine.
19. Pénalités et bonus
Développer un moteur configurable permettant de proposer et appliquer les pénalités contractuelles.
Types de manquements possibles :
* Retard imputable au partenaire.
* Non-présentation.
* Annulation abusive.
* Défaut de communication.
* Non-respect d'une procédure.
* Non-conformité professionnelle documentée.
* Colis endommagé.
* Colis perdu.
* Preuve invalide.
* Fausse déclaration.
* Non-respect du contrat.
Distinguer impérativement les responsabilités :
* PLATFORM
* MERCHANT
* CUSTOMER
* LOGISTICS_PARTNER
* COURIER
* TRAFFIC
* FORCE_MAJEURE
* UNKNOWN
Prévoir :
* Détection.
* Justificatifs.
* Proposition de pénalité.
* Validation.
* Notification.
* Contestation.
* Examen.
* Annulation.
* Ajustement.
* Application financière.
* Historique complet.
Une pénalité financière doit être autorisée par une règle contractuelle en vigueur.
Les cas incertains doivent faire l'objet d'une vérification humaine.
Prévoir des bonus de performance, de ponctualité, de satisfaction et de disponibilité opérationnelle.
20. Rémunération des partenaires
Les entreprises sont rémunérées selon les livraisons réalisées et validées.
Les règlements sont principalement mensuels, mais doivent pouvoir être configurés :
* Quotidiens.
* Hebdomadaires.
* Bimensuels.
* Mensuels.
* Personnalisés.
Développer :
* Registre des rémunérations.
* Calcul par livraison.
* Historique des grilles tarifaires.
* Périodes de règlement.
* Lignes de règlement.
* Pénalités.
* Bonus.
* Ajustements.
* Retenues justifiées.
* Factures.
* Avoirs.
* Rapprochements.
* Contestations.
* Validation financière.
* Export comptable.
* Relevés partenaires.
Formule générale :
Rémunération brute + bonus - pénalités validées ± ajustements = montant net à régler, sous réserve des taxes et obligations applicables.
Les écritures financières doivent être immuables ou corrigées par des écritures compensatoires.
Une livraison ne doit jamais être rémunérée deux fois.
Ne pas créer un système bancaire ou de paiement complet si un domaine financier existe déjà.
Le Delivery Service calcule les obligations envers les partenaires et communique avec les services financiers autorisés.
21. Preuves de livraison
Supporter plusieurs types de preuves :
* OTP.
* Confirmation client.
* Signature.
* Photographie autorisée.
* QR Code.
* Code de collecte.
* Code de remise.
* Horodatage.
* Confirmation géographique indicative.
Le Media Service doit gérer les fichiers.
Le Delivery Service doit gérer les références, métadonnées, autorisations et validations.
Une position GPS ne doit pas constituer à elle seule une preuve certaine de remise physique du colis.
Les preuves doivent être protégées contre les manipulations, accès non autorisés et réutilisations frauduleuses.
22. Incidents et litiges
Développer un système complet de gestion des incidents :
* Client absent.
* Adresse incorrecte.
* Boutique fermée.
* Colis indisponible.
* Panne de véhicule.
* Accident.
* Retard important.
* Refus de réception.
* Colis endommagé.
* Colis perdu.
* Problème de communication.
* Impossibilité de livraison.
* Retour nécessaire.
* Réclamation client.
* Contestation partenaire.
Prévoir :
* Catégorie.
* Gravité.
* Description.
* Justificatifs.
* Acteur déclarant.
* Responsable présumé.
* Responsable confirmé.
* Statut.
* Historique.
* Résolution.
* Compensation éventuelle.
* Notifications.

PARTIE III — API LOGISTIQUE PARTENAIRES
23. Objectif
Permettre aux entreprises disposant de leur propre logiciel de livraison de s'intégrer directement à notre plateforme.
Ces entreprises ne doivent pas être obligées d'utiliser nos interfaces de gestion opérationnelle.
L'intégration doit être bidirectionnelle.
Notre plateforme transmet les missions autorisées.
Le partenaire accepte ou refuse la mission, affecte ses ressources et transmet les informations nécessaires au suivi.
24. Partner API
Créer une API professionnelle versionnée.
Prévoir notamment les fonctionnalités :
* Consultation des offres.
* Acceptation.
* Refus.
* Consultation des missions affectées.
* Affectation des livreurs.
* Transmission des statuts.
* Transmission des positions professionnelles.
* Transmission des ETA.
* Transmission des preuves.
* Déclaration des incidents.
* Déclaration des capacités.
* Consultation des règlements.
* Consultation des performances.
* Consultation des SLA.
* Contestation des pénalités.
Prévoir également la création de demandes de livraison externes si cette fonctionnalité est activée contractuellement pour une entreprise.
Séparer les API de consommation de missions des API de création de demandes externes.
Les endpoints exacts doivent respecter les conventions existantes.
25. Webhooks
Implémenter des webhooks versionnés.
Événements potentiels :
* DeliveryOffered
* DeliveryAssigned
* DeliveryCancelled
* DeliveryUpdated
* PickupReady
* AssignmentExpired
* SettlementPublished
* PenaltyProposed
* PenaltyValidated
* IncidentUpdated
Les webhooks doivent disposer :
* Identifiant unique d'événement.
* Signature cryptographique HMAC.
* Horodatage.
* Protection contre le rejeu.
* Rotation des secrets.
* Retries progressifs.
* Historique des tentatives.
* Dead Letter.
* Possibilité de rejeu autorisé.
* Désactivation temporaire.
* Journal d'audit.
Protéger les webhooks sortants contre les attaques SSRF et les destinations réseau non autorisées.
26. Sécurité de l'API
Intégrer les services existants :
* Auth Service.
* Security Service.
* Gateway Service.
* Quotas Service.
* Platform Service.
* User Service.
Utiliser OAuth2 Client Credentials ou le mécanisme équivalent déjà existant.
Prévoir des scopes granulaires.
Exemples :
* delivery:offers:read
* delivery:offers:accept
* delivery:missions:read
* delivery:status:write
* delivery:location:write
* delivery:proof:write
* delivery:settlement:read
* delivery:capacity:write
Appliquer une isolation stricte par organisation.
Une entreprise ne doit pouvoir consulter que les missions et données pour lesquelles elle est autorisée.
Les offres non acceptées ne doivent pas exposer les adresses exactes, noms, numéros de téléphone ou autres informations personnelles inutiles.
Prévoir :
* Idempotency-Key.
* Rate limiting.
* Quotas.
* Validation des entrées.
* Pagination.
* OpenAPI.
* Documentation développeur.
* Sandbox.
* Credentials de test.
* Journalisation.
* Rotation des secrets.
* Révocation immédiate.
* Contract tests.

PARTIE IV — GEOLOCATION SERVICE
27. Vision
Le Geolocation Service doit constituer une infrastructure géospatiale transversale pour toute la plateforme.
Il ne doit pas être exclusivement dédié à la livraison.
Il doit pouvoir servir :
* La marketplace.
* Les utilisateurs.
* Les commerçants.
* Les entreprises.
* La livraison.
* Les systèmes de proximité.
* Les statistiques géographiques.
* Les stratégies d'expansion.
* Les futurs services de mobilité.
Le service doit fournir des informations géographiques, mais ne doit pas prendre de décisions commerciales qui appartiennent aux autres domaines.
28. Stack géographique cible
Privilégier les solutions établies, ouvertes et auto-hébergeables.
Technologies candidates :
* OpenStreetMap pour les données cartographiques.
* MapLibre GL JS pour l'affichage web.
* PostgreSQL et PostGIS pour les données spatiales.
* Valhalla pour les itinéraires.
* Redis GEO pour les positions actives.
* H3 pour les index et agrégations géographiques.
* Nominatim pour le géocodage.
* Martin pour la distribution des tuiles vectorielles.
* PMTiles pour une distribution économique des cartes.
* VROOM pour l'optimisation avancée.
* Fournisseurs externes de trafic interchangeables.
Avant de sélectionner définitivement une technologie, vérifier :
* Maturité.
* Licence.
* Compatibilité avec le projet.
* État de maintenance.
* Couverture au Mali.
* Consommation des ressources.
* Facilité de déploiement.
* Coûts d'exploitation.
* Limites.
* Qualité des données.
Ne pas dépendre des serveurs publics de démonstration comme infrastructure de production.
Ne pas multiplier les composants remplissant les mêmes fonctions.
29. Modules géographiques
Prévoir :
* location
* address
* mapping
* geocoding
* reversegeocoding
* tracking
* geofencing
* routing
* matrix
* proximity
* traffic
* eta
* spatialaggregation
* heatmap
* mobility
* optimization
* provider
* privacy
* shared
30. Gestion géographique des adresses
Implémenter :
* Sélection manuelle sur carte.
* Géocodage.
* Géocodage inverse.
* Recherche de lieux.
* Recherche de quartiers.
* Recherche de points d'intérêt.
* Normalisation d'adresses.
* Validation des coordonnées.
* Détection des incohérences.
* Gestion des points de repère.
Supporter les adresses incomplètes fréquentes au Mali.
La sélection GPS ou cartographique doit pouvoir fonctionner même lorsque le géocodage postal n'est pas suffisamment précis.
31. Zonage et Geofencing
Développer une gestion flexible des zones géographiques.
Types :
* ADMINISTRATIVE
* COMMERCIAL
* DELIVERY
* PRICING
* PARTNER_COVERAGE
* HIGH_DEMAND
* CONGESTION
* MARKETING
* EXPANSION
* RESTRICTED
* TEMPORARILY_UNAVAILABLE
Supporter :
* Polygones.
* Multi-polygones.
* Cercles lorsque pertinent.
* GeoJSON.
* H3.
* Zones imbriquées.
* Zones superposées.
* Priorités.
* Versions.
* Dates d'effet.
* Activation et désactivation.
Implémenter :
* Point in polygon.
* Recherche de zones.
* Intersections.
* Calcul de surfaces.
* Distances.
* Recherche de proximité.
* Zones accessibles par durée.
* Détection d'entrée et de sortie pour les entités dont le suivi est autorisé.
Prévoir des outils de création et d'édition des zones sur une carte dans l'administration web.
Le zonage géographique appartient au Geolocation Service.
Les politiques commerciales associées aux zones appartiennent au service métier concerné.
32. Routing et matrices
Implémenter :
* Calcul d'itinéraire.
* Distance routière.
* Durée estimée.
* Itinéraires alternatifs.
* Routing selon véhicule.
* Multi-stop routing.
* Distance matrix.
* Time matrix.
* Isochrones.
* Map matching.
* Estimation des temps de collecte.
* Estimation des temps de livraison.
* Détection des zones inaccessibles.
Supporter différents profils :
* Piéton.
* Vélo.
* Moto.
* Voiture.
* Camionnette.
* Poids lourd lorsque les données permettent ce profil.
Valhalla doit être intégré via un port métier et un adaptateur interchangeable.
33. Abstraction des fournisseurs
Définir des interfaces internes indépendantes :
* RoutingProvider.
* MatrixProvider.
* GeocodingProvider.
* ReverseGeocodingProvider.
* TrafficProvider.
* MapMatchingProvider.
* OptimizationProvider.
* TileProvider.
Implémenter les adaptateurs nécessaires :
* ValhallaAdapter.
* NominatimAdapter.
* InternalTrafficAdapter.
* ExternalTrafficAdapter.
* VroomAdapter si nécessaire.
Prévoir la possibilité de connecter Mapbox, Google Maps, HERE ou TomTom sans modifier les domaines métier.
Les fournisseurs externes doivent être configurables.
Implémenter :
* Timeouts.
* Circuit breakers.
* Retries contrôlés.
* Fallback.
* Health checks.
* Gestion des quotas.
* Budget par fournisseur.
* Alertes de consommation.
* Cache compatible avec les licences.
* Mesure de qualité.
* Comparaison des résultats.
* Dégradation contrôlée.
Le fonctionnement principal de la plateforme doit rester possible en cas d'indisponibilité d'un fournisseur de trafic externe.
34. Tracking professionnel temps réel
Développer un système de suivi des livreurs et véhicules pendant les périodes d'activité autorisées.
Chaque position peut contenir :
* Identifiant de l'entité.
* Identifiant de session de tracking.
* Identifiant de mission lorsque pertinent.
* Latitude.
* Longitude.
* Précision.
* Altitude lorsque utile.
* Vitesse lorsque disponible.
* Direction lorsque disponible.
* Horodatage du terminal.
* Horodatage serveur.
* Source.
* Indicateurs de qualité.
Implémenter :
* Validation des coordonnées.
* Validation des timestamps.
* Détection des données obsolètes.
* Déduplication.
* Gestion des positions hors ordre.
* Détection des sauts GPS incohérents.
* Filtrage des positions imprécises.
* Map matching.
* Dernière position.
* Historique limité.
* Recherche de proximité.
* Détection de perte de signal.
* Gestion du réseau instable.
* Buffer temporaire côté client.
* Envoi par lots lorsque pertinent.
* Fréquence adaptative.
* Backpressure.
* Gestion des pics de télémétrie.
Utiliser Redis pour les dernières positions et les recherches rapides.
Utiliser PostGIS et un partitionnement temporel approprié pour l'historique nécessaire.
Prévoir des politiques automatiques d'expiration.
35. Tracking sur le web
Notre plateforme est actuellement exclusivement web.
Implémenter une interface livreur responsive, idéalement sous forme de PWA.
Utiliser l'API Geolocation du navigateur.
Prendre en compte :
* HTTPS obligatoire.
* Autorisation du navigateur.
* Précision variable.
* Compatibilité navigateur.
* Connexion mobile instable.
* Batterie.
* Mise en arrière-plan.
* Suspension des onglets.
* Verrouillage de l'écran.
* Reprise de session.
* Permissions révoquées.
Ne jamais prétendre qu'une PWA garantit un tracking GPS continu lorsque le navigateur est suspendu ou l'écran verrouillé.
Le client doit pouvoir voir :
* La dernière position autorisée du livreur.
* L'heure de mise à jour.
* L'état du signal.
* L'heure estimée d'arrivée.
* Le statut métier de la livraison.
Limiter l'accès du client aux données de la mission qui le concerne, et uniquement pendant la période nécessaire.
Préparer des API compatibles avec une future application native sans imposer de réécriture des services backend.
36. Géolocalisation des clients
Permettre aux utilisateurs d'activer leur localisation pour bénéficier des services géographiques.
Finalités légitimes possibles :
* Découvrir les boutiques à proximité.
* Identifier les produits disponibles localement.
* Vérifier la couverture de livraison.
* Estimer les frais de livraison.
* Sélectionner une adresse.
* Obtenir des recommandations locales.
* Détecter les zones où la demande agrégée est importante.
* Améliorer la couverture commerciale.
Prévoir une expérience fonctionnelle lorsque l'utilisateur refuse la géolocalisation.
Permettre le choix manuel du quartier ou de l'adresse.
Distinguer :
* Permission technique du navigateur.
* Consentement ou autre base légale appropriée.
* Finalité opérationnelle.
* Finalité analytique.
* Finalité marketing.
Ne pas mettre en place de surveillance permanente des déplacements individuels des clients.
Ne pas collecter automatiquement leur historique GPS précis en arrière-plan.
Pour les besoins statistiques et marketing, privilégier des zones approximatives et des agrégations H3.
Ne pas permettre la consultation arbitraire des positions individuelles par les administrateurs ou partenaires.
37. Trafic routier
Développer un moteur de Traffic Intelligence combinant plusieurs sources :
* Données cartographiques.
* Vitesses théoriques.
* Données historiques.
* Données professionnelles agrégées des flottes.
* Fournisseurs externes compatibles.
* Observations récentes.
* Incidents routiers disponibles légalement.
Le système doit pouvoir mesurer :
* Vitesse habituelle par tronçon.
* Vitesse observée.
* Niveau de congestion.
* Temps de trajet.
* Variations temporelles.
* Heures de pointe.
* Qualité des estimations.
* Nombre d'observations.
* Fraîcheur des données.
Implémenter des mécanismes permettant de ne pas confondre :
* Arrêt de livraison.
* Stationnement.
* Mauvaise précision GPS.
* Panne.
* Embouteillage.
* Arrêt professionnel.
Prévoir un score de confiance.
Les données produites doivent être agrégées et ne pas exposer les trajets individuels des personnes.
Évaluer réellement la couverture des fournisseurs de trafic à Bamako avant de souscrire un service commercial.
Ne jamais présenter une estimation historique comme une mesure certaine du trafic en temps réel.
38. ETA Engine
Développer un moteur d'estimation des durées.
Variables potentielles :
* Distance routière.
* Type de véhicule.
* Conditions de circulation.
* Heure.
* Jour.
* Zone.
* Temps moyen de collecte.
* Temps moyen de remise.
* Données historiques.
* Nombre d'arrêts.
* Charge opérationnelle.
* Incertitude des données.
Supporter plusieurs versions :
* ETA_BASELINE.
* ETA_TRAFFIC_ADJUSTED.
* ETA_HISTORICAL.
* ETA_ML.
Fournir une estimation centrale et, lorsque possible, un intervalle d'incertitude.
Mesurer les écarts entre ETA et durée réelle.
39. Intelligence géographique
Produire des agrégats permettant d'identifier :
* Zones à forte fréquentation.
* Zones à forte concentration de commandes.
* Zones à forte demande de livraison.
* Zones insuffisamment desservies.
* Zones à forte concentration de commerçants.
* Zones de forte congestion.
* Zones à fort potentiel commercial.
* Évolution de la demande par zone.
* Demande par heure.
* Demande par jour.
* Origines et destinations agrégées.
* Besoins en capacité logistique.
Utiliser H3 et PostGIS.
Le Geolocation Service produit les informations géospatiales nécessaires.
L'Analytics Service exploite ces informations pour les analyses commerciales et stratégiques.

PARTIE V — ANALYTICS SERVICE ET DATA INTELLIGENCE
40. Vision stratégique
L'Analytics Service doit devenir le cerveau décisionnel et algorithmique de l'ensemble de la plateforme.
Il doit être transversal et indépendant.
Il ne doit pas se limiter à produire des statistiques simples.
Il doit permettre :
* Business Intelligence.
* Product Analytics.
* Customer Analytics.
* Merchant Analytics.
* Logistics Analytics.
* Geographic Analytics.
* Marketing Analytics.
* Recommandations personnalisées.
* Segmentation.
* Prévisions.
* Détection d'anomalies.
* Optimisation commerciale.
* Analyse de la conversion.
* Aide à la décision.
* Analyse des performances.
* Mesure de l'efficacité des campagnes.
* Développement de nouveaux services basés sur des données agrégées.
Concevoir le service pour une évolution vers le Machine Learning, sans imposer immédiatement une infrastructure ML complexe.
41. Architecture Data
Architecture cible :
Services opérationnels et frontend web → Kafka → Validation et traitement → Enrichissement autorisé → Agrégation → Stockage analytique → Algorithmes → API analytiques → Interfaces et décisions métier.
Technologies candidates :
* Kafka.
* Kafka Streams.
* ClickHouse.
* PostgreSQL pour la configuration analytique.
* Redis pour certains résultats calculés.
* Apache Superset pour la BI interne.
* H3.
* Parquet.
* Stockage objet S3 compatible.
* Apache Iceberg à terme.
* Python pour certains entraînements ML lorsque nécessaire.
* ONNX Runtime ou autre mécanisme portable pour l'inférence lorsque pertinent.
* MLflow à terme.
* Apache Flink uniquement si les besoins dépassent raisonnablement Kafka Streams.
Privilégier une architecture économique et progressive.
Ne pas introduire une plateforme Big Data disproportionnée par rapport au volume réel.
42. Modules analytiques
Prévoir :
* ingestion
* eventcatalog
* eventvalidation
* dataprocessing
* dataquality
* productanalytics
* customeranalytics
* merchantanalytics
* logisticsanalytics
* partneranalytics
* geoanalytics
* financialanalytics
* marketinganalytics
* segmentation
* attribution
* recommendation
* personalization
* forecasting
* anomalydetection
* experimentation
* scoring
* reporting
* featureengineering
* modelregistry
* modelmonitoring
* governance
* privacy
* shared
Ces modules ne doivent pas automatiquement devenir des microservices indépendants.
43. Collecte des événements
Créer un catalogue d'événements analytiques standardisés.
Les événements doivent provenir de sources fiables :
* Frontend web pour les interactions.
* Backend pour les événements métier confirmés.
* Kafka pour les événements distribués.
* Services propriétaires pour les données de référence.
* Geolocation Service pour les agrégats géographiques.
Ne pas utiliser un événement frontend comme source certaine de paiement, commande confirmée ou livraison réussie.
Ces événements doivent provenir des services métier responsables.
44. Product Analytics
Collecter les événements autorisés :
* SessionStarted.
* SessionEnded.
* PageViewed.
* ProductViewed.
* ProductSearched.
* SearchResultClicked.
* SearchNoResults.
* MerchantViewed.
* CategoryViewed.
* ProductAddedToWishlist.
* ProductAddedToCart.
* ProductRemovedFromCart.
* CheckoutStarted.
* CheckoutAbandoned.
* OrderConfirmed.
* OrderCancelled.
* OrderCompleted.
* DeliveryQuoteRequested.
* DeliveryQuoteAccepted.
* DeliveryQuoteRejected.
* DeliveryCompleted.
* ProductRated.
* DeliveryRated.
* PromotionViewed.
* PromotionClicked.
* PromotionRedeemed.
* RecommendationViewed.
* RecommendationClicked.
* RecommendationPurchased.
* ServiceUnavailableInZone.
Chaque événement doit posséder un schéma validé.
Ne pas mettre en place de collecte indiscriminée des frappes clavier, du contenu des formulaires, des mots de passe, des données bancaires, des communications privées ou des activités hors de notre plateforme.
Éviter le fingerprinting intrusif et les techniques de contournement du refus de consentement.
45. Analyse des parcours utilisateurs
Implémenter :
* Analyse des sessions.
* Analyse des pages.
* Analyse des parcours.
* Entonnoirs de conversion.
* Analyse des abandons.
* Temps d'engagement.
* Fréquence d'utilisation.
* Cohortes.
* Rétention.
* Taux de retour.
* Analyse des points de friction.
* Analyse de recherche.
* Analyse des produits sans résultat.
* Analyse des conversions par catégorie.
* Analyse de performance des interfaces.
Prévoir des statistiques en temps réel et historiques.
Utiliser des identifiants analytiques pseudonymisés lorsque nécessaire.
Les utilisateurs doivent pouvoir gérer leurs préférences analytiques et marketing selon les règles applicables.
46. Customer Analytics
Produire des indicateurs :
* Utilisateurs actifs quotidiens.
* Utilisateurs actifs hebdomadaires.
* Utilisateurs actifs mensuels.
* Fréquence des commandes.
* Panier moyen.
* Montant total des commandes.
* Ancienneté.
* Rétention.
* Réactivation.
* Satisfaction.
* Préférences de catégories.
* Préférences de produits.
* Préférences de services.
* Conversion.
* Sensibilité agrégée aux frais de livraison.
* Utilisation des promotions.
Prévoir des profils analytiques à finalité définie, limités aux données nécessaires.
Éviter l'inférence de caractéristiques sensibles ou l'exploitation de vulnérabilités personnelles.
47. Segmentation
Implémenter plusieurs algorithmes.
RFM
* Recency.
* Frequency.
* Monetary.
Permettre une segmentation configurable :
* Nouveaux clients.
* Clients actifs.
* Clients réguliers.
* Clients fidèles.
* Clients occasionnels.
* Clients inactifs.
* Clients à forte valeur commerciale.
* Clients en risque de désengagement.
Cohort Analysis
Analyser des groupes selon :
* Date d'inscription.
* Première commande.
* Canal d'acquisition.
* Première catégorie achetée.
* Campagne.
* Région ou zone géographique suffisamment agrégée.
Clustering
Prévoir :
* K-Means.
* MiniBatch K-Means.
* Clustering hiérarchique si pertinent.
* DBSCAN pour certains besoins géographiques ou comportementaux agrégés.
Ne pas introduire un algorithme de clustering sans mécanisme d'évaluation de la qualité des groupes.
48. Recommendation Engine
Concevoir un moteur de recommandation complet et évolutif.
Les recommandations peuvent concerner :
* Produits.
* Catégories.
* Boutiques.
* Services.
* Produits complémentaires.
* Produits similaires.
* Produits populaires.
* Nouveautés.
* Offres promotionnelles pertinentes.
* Produits disponibles dans une zone.
* Services disponibles à proximité.
* Produits régulièrement achetés ensemble.
* Produits susceptibles d'intéresser un utilisateur selon ses interactions autorisées.
Niveau 1 — Popularity Based
Implémenter :
* Produits populaires.
* Produits tendances.
* Produits populaires par catégorie.
* Produits populaires par zone agrégée.
* Produits populaires par période.
* Nouveautés.
* Meilleures ventes.
* Produits bien évalués.
Utiliser des fenêtres temporelles et une décroissance de popularité.
Éviter qu'un ancien produit reste indéfiniment dominant.
Niveau 2 — Content-Based Filtering
Construire des caractéristiques à partir :
* Catégorie.
* Sous-catégorie.
* Marque.
* Description.
* Attributs.
* Prix.
* Tags.
* Disponibilité.
* Caractéristiques métier.
Algorithmes candidats :
* TF-IDF.
* Cosine Similarity.
* BM25 lorsque pertinent.
* Similarité vectorielle.
* Embeddings de produits.
Permettre :
* Produits similaires.
* Recommandations selon les centres d'intérêt autorisés.
* Recommandations pour les nouveaux produits.
Niveau 3 — Collaborative Filtering
Exploiter les interactions autorisées et pseudonymisées.
Prévoir :
* Item-based collaborative filtering.
* User-based collaborative filtering lorsque justifié.
* Matrix factorization.
* Alternating Least Squares pour feedback implicite.
* Bayesian Personalized Ranking lorsque pertinent.
Utiliser comme signaux potentiels :
* Consultation.
* Favori.
* Ajout au panier.
* Achat confirmé.
* Évaluation.
* Réachat.
Attribuer des pondérations configurables.
Ne pas assimiler automatiquement une consultation à une préférence forte.
Niveau 4 — Association Rules
Implémenter :
* Frequently Bought Together.
* Apriori.
* FP-Growth.
* Support.
* Confidence.
* Lift.
Permettre :
* Recommandations complémentaires.
* Suggestions dans le panier.
* Packs de produits.
* Cross-selling.
Éviter les associations statistiquement fragiles avec des seuils minimums d'observations.
Niveau 5 — Hybrid Recommendation
Combiner :
* Popularité.
* Similarité.
* Collaborative filtering.
* Associations.
* Préférences explicites.
* Disponibilité.
* Contexte de navigation autorisé.
* Zone approximative.
* Fraîcheur.
* Diversité.
* Historique d'achat pertinent.
Le modèle doit produire une liste de candidats, puis appliquer un ranking.
Niveau 6 — Learning to Rank
Prévoir ultérieurement :
* Logistic Regression.
* Gradient Boosting.
* LightGBM ou XGBoost.
* LambdaMART.
* Modèles de ranking adaptés.
N'introduire ces modèles que lorsque les données d'entraînement et les métriques sont suffisantes.
Niveau 7 — Semantic Recommendation
Prévoir une évolution vers :
* Embeddings de descriptions.
* Similarité sémantique.
* Recommandation contextuelle.
* Recherche hybride lexicale et vectorielle.
Préférer des modèles auto-hébergeables lorsque leur qualité et leurs coûts sont adaptés.
Évaluer pgvector ou un autre moteur vectoriel uniquement si un besoin réel est établi.
Ne pas imposer une API d'intelligence artificielle commerciale pour chaque recommandation.
49. Pipeline de recommandation
Construire un pipeline en plusieurs étapes :
1. Détermination du contexte autorisé.
2. Génération des candidats.
3. Application des contraintes métier.
4. Calcul des caractéristiques.
5. Scoring.
6. Ranking.
7. Re-ranking.
8. Diversification.
9. Contrôle de disponibilité.
10. Production des résultats.
11. Enregistrement des impressions autorisées.
12. Mesure des interactions.
13. Évaluation de performance.
Filtrer les produits :
* Supprimés.
* Indisponibles.
* Inactifs.
* Non autorisés.
* Non livrables dans la zone lorsque pertinent.
* Provenant de commerçants suspendus.
* Incompatibles avec les contraintes de la plateforme.
Les recommandations ne doivent pas remplacer les validations métier du Market Service.
Les données de disponibilité et prix doivent être confirmées par une projection suffisamment fraîche ou le service propriétaire.
50. Cold Start
Gérer explicitement :
* Nouvel utilisateur.
* Utilisateur refusant la personnalisation.
* Nouveau produit.
* Nouvelle boutique.
* Nouvelle zone.
* Nouveau service.
Utiliser :
* Popularité générale.
* Nouveautés.
* Catégories sélectionnées volontairement.
* Tendances locales agrégées.
* Similarité de contenu.
* Diversification.
* Exploration contrôlée.
Le système doit fonctionner même sans historique personnel.
51. API de recommandation
Prévoir des API permettant notamment :
* Recommandations pour la page d'accueil.
* Recommandations pour une fiche produit.
* Produits similaires.
* Produits complémentaires.
* Recommandations de panier.
* Recommandations de boutiques.
* Produits populaires.
* Tendances.
* Recommandations locales.
* Services pertinents.
* Recommandations non personnalisées.
Chaque réponse peut contenir :
* Identifiant du produit ou service.
* Score interne lorsque nécessaire.
* Type de recommandation.
* Version du modèle.
* Explication simple.
* Identifiant de requête.
* Date de calcul.
* Durée de validité.
Exemples d'explications :
* Produits similaires à celui-ci.
* Populaire dans cette catégorie.
* Souvent acheté avec ce produit.
* Disponible près de votre zone.
* Basé sur vos préférences autorisées.
Le moteur doit supporter une désactivation de la personnalisation.
52. Évaluation des recommandations
Mesurer :
* Precision@K.
* Recall@K.
* NDCG@K.
* MAP@K.
* Coverage.
* Diversity.
* Novelty.
* Calibration.
* Click-through rate.
* Conversion rate.
* Add-to-cart rate.
* Revenus incrémentaux.
* Satisfaction.
* Taux de recommandations indisponibles.
* Latence.
Ne pas optimiser uniquement les clics.
Évaluer la valeur réelle pour l'utilisateur et la plateforme.
Prévoir des mécanismes évitant la concentration excessive sur quelques commerçants et produits dominants.
Les recommandations sponsorisées doivent être clairement identifiées et distinctes du ranking organique.
53. Marketing Analytics
Développer :
* Analyse des campagnes.
* Segmentation autorisée.
* Analyse des conversions.
* Analyse des canaux d'acquisition.
* Taux de clic.
* Taux de conversion.
* Coût d'acquisition.
* Customer Acquisition Cost.
* Customer Lifetime Value.
* Retour sur dépenses publicitaires.
* Performance des promotions.
* Performance des coupons.
* Analyse des campagnes de réactivation.
* Analyse des programmes de fidélité.
Prévoir plusieurs modèles d'attribution :
* First Touch.
* Last Touch.
* Linear.
* Time Decay.
* Modèles avancés lorsque les données le permettent.
Ne pas présenter une corrélation ou une attribution estimée comme une preuve certaine de causalité.
Utiliser les expériences contrôlées lorsque possible.
54. Customer Lifetime Value
Développer progressivement des méthodes d'estimation de la valeur commerciale :
* CLV historique.
* CLV basée sur la fréquence.
* CLV basée sur la marge.
* BG/NBD lorsque pertinent.
* Gamma-Gamma lorsque les hypothèses sont satisfaites.
* Modèles supervisés à terme.
Utiliser de préférence la marge réelle plutôt que le seul chiffre d'affaires.
Documenter les limites et les hypothèses.
55. Churn Prediction
Prévoir un moteur d'identification du risque de désengagement.
Caractéristiques possibles :
* Temps depuis la dernière commande.
* Évolution de la fréquence.
* Évolution de l'engagement.
* Annulations.
* Satisfaction.
* Expériences de livraison.
* Évolution de l'utilisation.
Algorithmes candidats :
* Règles métier.
* Logistic Regression.
* Random Forest.
* Gradient Boosting.
Mesurer la qualité avec des données temporellement séparées.
Les actions de réactivation doivent respecter les préférences marketing de l'utilisateur.
56. Merchant Analytics
Produire pour chaque commerçant autorisé :
* Vues.
* Commandes.
* Taux de conversion.
* Produits populaires.
* Panier moyen.
* Produits ajoutés au panier.
* Abandons.
* Évaluations.
* Disponibilité.
* Performance commerciale.
* Délais de préparation.
* Taux d'annulation.
* Performance de livraison.
* Demande non satisfaite.
* Opportunités de diversification.
Prévoir des recommandations professionnelles :
* Produits à réapprovisionner.
* Catégories à développer.
* Produits à faible conversion.
* Périodes de forte demande.
* Amélioration du catalogue.
* Optimisation des horaires.
* Opportunités de promotion.
Ne pas exposer aux commerçants les informations individuelles ou confidentielles de leurs concurrents.
57. Logistics Analytics
Produire :
* Nombre de livraisons.
* Nombre de livraisons réussies.
* Temps moyen de livraison.
* Temps médian.
* Percentiles P90 et P95.
* Temps de collecte.
* Temps de dispatching.
* Taux de réussite.
* Taux d'annulation.
* Taux de retard.
* Taux de réaffectation.
* Coût moyen.
* Revenu moyen.
* Marge moyenne.
* Distance moyenne.
* Capacité utilisée.
* Performance par partenaire.
* Performance par agence.
* Performance par type de véhicule.
* Performance par zone.
* Performance par période.
* Qualité des ETA.
* Réclamations.
* Pénalités.
* Bonus.
Le service analytique ne doit pas modifier directement les statuts opérationnels ni les écritures financières.
58. Geographic Analytics
Développer des analyses spatiales permettant d'identifier :
* Répartition des utilisateurs actifs par zone agrégée.
* Zones à forte utilisation.
* Zones à forte conversion.
* Zones à forte demande.
* Zones générant le plus de commandes.
* Zones générant le plus de livraisons.
* Zones générant le plus de revenus.
* Zones à forte rentabilité.
* Zones à faible couverture.
* Zones de demande non satisfaite.
* Zones nécessitant de nouveaux commerçants.
* Zones nécessitant de nouveaux partenaires logistiques.
* Tendances horaires.
* Tendances hebdomadaires.
* Tendances saisonnières.
Implémenter des cartes de chaleur H3.
Prévoir des agrégations multi-résolutions.
Appliquer des seuils de population et des mécanismes empêchant l'identification des utilisateurs dans les zones peu fréquentées.
Ne pas transformer les cartes marketing en outils de visualisation des déplacements individuels.
59. Market Opportunity Scoring
Développer un algorithme d'évaluation du potentiel commercial par zone.
Variables possibles :
* Demande agrégée.
* Commandes.
* Recherches sans résultat.
* Nombre de commerçants.
* Couverture commerciale.
* Couverture logistique.
* Taux de conversion.
* Revenus.
* Croissance.
* Coûts logistiques.
* Disponibilité des partenaires.
* Données démographiques publiques et licites lorsque pertinentes.
Produire :
* Score de potentiel.
* Score de maturité.
* Score de couverture.
* Score de rentabilité.
* Score de demande non satisfaite.
* Niveau de confiance.
* Explication du score.
Utiliser ces résultats pour orienter la prospection, l'expansion, les partenariats et l'allocation des ressources.
60. Demand Forecasting
Prévoir des algorithmes de prévision de la demande.
Commencer par des baselines :
* Moyennes mobiles.
* Moyennes pondérées.
* Seasonal naive.
* Exponential Smoothing.
Puis évaluer :
* ARIMA.
* SARIMA.
* Prophet.
* Gradient Boosting.
* LightGBM.
* Modèles neuronaux uniquement si justifiés.
Prévoir des prévisions :
* Par heure.
* Par jour.
* Par semaine.
* Par catégorie.
* Par zone agrégée.
* Par boutique.
* Par entreprise logistique.
* Par type de prestation.
Mesurer :
* MAE.
* RMSE.
* WAPE.
* MASE lorsque pertinent.
Fournir des intervalles d'incertitude.
Éviter les fuites de données entre entraînement et validation.
61. Fleet Forecasting et Capacity Planning
Exploiter les prévisions de demande pour recommander :
* Nombre de livreurs nécessaires.
* Nombre de motos nécessaires.
* Nombre de voitures nécessaires.
* Répartition des capacités par zone.
* Besoins par créneau.
* Zones à renforcer.
* Besoins en nouveaux partenaires.
* Réorganisation des agences.
* Besoins en capacité supplémentaire.
L'Analytics Service produit des recommandations.
Le Delivery Service reste responsable des décisions d'affectation et d'exécution.
62. Anomaly Detection
Développer une détection d'anomalies pour :
* Commandes inhabituelles.
* Annulations anormales.
* Évolution inhabituelle des revenus.
* Écarts de règlements.
* Événements dupliqués.
* Hausse des échecs de livraison.
* Anomalies GPS professionnelles.
* Incohérences de durée.
* Anomalies de consommation API.
* Évaluations suspectes.
* Utilisation abusive des promotions.
* Dégradation de la conversion.
* Dégradation des partenaires.
Algorithmes candidats :
* Règles métier.
* Z-score.
* Median Absolute Deviation.
* Interquartile Range.
* Isolation Forest.
* Local Outlier Factor.
* Modèles temporels.
Une anomalie ne doit pas être assimilée automatiquement à une fraude.
Prévoir des scores de confiance, explications, alertes et procédures de vérification.
63. Optimisation commerciale
Prévoir des algorithmes pour :
* Recommandation de promotions.
* Analyse de rentabilité des campagnes.
* Sélection de catégories à promouvoir.
* Optimisation des budgets marketing.
* Optimisation des frais de livraison par zone.
* Détection des produits à fort potentiel.
* Détection des opportunités commerciales.
* Estimation de l'impact des subventions de livraison.
* Analyse des seuils de livraison gratuite.
Les recommandations tarifaires doivent être fondées sur des conditions objectives, agrégées et contrôlables.
Ne pas développer de mécanismes de discrimination tarifaire abusive ou de manipulation personnalisée des utilisateurs.
64. A/B Testing et expérimentation
Créer un moteur d'expérimentation permettant :
* Groupes de contrôle.
* Variantes.
* Allocation stable.
* Configuration.
* Activation.
* Désactivation.
* Mesure des impressions.
* Mesure des conversions.
* Analyse statistique.
* Critères d'arrêt.
* Métriques de garde-fou.
* Historique.
* Versionnement.
Tester notamment :
* Algorithmes de recommandation.
* Présentation des produits.
* Organisation des catégories.
* Expérience de commande.
* Présentation des frais de livraison.
* Promotions.
* Parcours de recherche.
* Fonctionnalités commerciales.
Respecter les préférences de confidentialité.
Éviter les expériences susceptibles de détériorer significativement les droits, la sécurité ou les intérêts financiers des utilisateurs.
65. MLOps et gouvernance des modèles
Prévoir progressivement :
* Feature engineering.
* Versionnement des datasets.
* Versionnement des caractéristiques.
* Versionnement des modèles.
* Model registry.
* Entraînements reproductibles.
* Évaluation hors ligne.
* Validation.
* Déploiement progressif.
* Champion/Challenger.
* Shadow testing.
* Canary release.
* Monitoring des modèles.
* Détection de drift.
* Mesure de la qualité.
* Explicabilité.
* Rollback.
* Audit des décisions.
Séparer les phases :
* Collecte.
* Préparation.
* Entraînement.
* Évaluation.
* Publication.
* Inférence.
* Surveillance.
Ne pas entraîner les modèles dans les threads traitant les requêtes WebFlux.
Prévoir des workers isolés pour les traitements intensifs.
Commencer avec Java et les technologies existantes lorsque cela est raisonnable.
Utiliser Python pour les besoins ML spécialisés si nécessaire, sans imposer prématurément un nouveau microservice métier.
Aucun modèle ne doit être promu en production simplement parce que son entraînement a réussi.
66. Tableaux de bord décisionnels
Développer plusieurs espaces analytiques.
Direction générale
* Croissance.
* Revenus.
* Volume commercial.
* Rentabilité.
* Utilisateurs actifs.
* Commandes.
* Livraisons.
* Expansion.
* Performance globale.
Marketing
* Acquisition.
* Conversion.
* Rétention.
* Segmentation.
* Campagnes.
* Promotions.
* Attribution.
* CLV.
* CAC.
Commercial
* Commerçants.
* Catégories.
* Produits.
* Demande.
* Opportunités.
* Recherche sans résultat.
* Zones à développer.
Logistique
* Missions actives.
* Capacité.
* Retards.
* Dispatching.
* Coûts.
* SLA.
* Incidents.
* Qualité.
Partenaires
* Missions.
* Performance.
* Revenus.
* Règlements.
* Pénalités.
* Bonus.
* Évaluations.
Géographique
* Cartes de chaleur.
* Zones de demande.
* Zones de livraison.
* Couverture.
* Congestion.
* Potentiel commercial.
Intelligence artificielle
* Qualité des modèles.
* Versions.
* Recommandations.
* Conversion.
* Précision.
* Drift.
* Entraînements.
* Alertes.
Tous les tableaux de bord doivent respecter les périmètres d'autorisation.
Prévoir des filtres, périodes, comparaisons, exports et agrégations.

PARTIE VI — KAFKA ET COMMUNICATION INTERSERVICES
67. Architecture événementielle
Utiliser exclusivement les conventions Kafka existantes ou les faire évoluer de manière compatible.
Prévoir des domaines d'événements :
* Order lifecycle.
* Delivery lifecycle.
* Delivery assignment.
* Partner lifecycle.
* Courier lifecycle.
* Fleet lifecycle.
* Delivery SLA.
* Delivery quality.
* Delivery settlement.
* Delivery incidents.
* Geo professional positions.
* Geo geofencing.
* Geo traffic aggregates.
* Geo demand aggregates.
* Analytics web events.
* Analytics product events.
* Analytics segmentation.
* Analytics recommendations.
* Analytics forecasting.
* Analytics model lifecycle.
* Privacy preferences.
Séparer les flux critiques des flux analytiques volumineux.
Les événements analytiques ne doivent pas saturer les consommateurs chargés du traitement des commandes et livraisons.
68. Topics candidats
Adapter les noms à la convention existante :
* delivery.lifecycle.v1
* delivery.assignment.v1
* delivery.partner.v1
* delivery.courier.v1
* delivery.fleet.v1
* delivery.sla.v1
* delivery.quality.v1
* delivery.settlement.v1
* delivery.incident.v1
* geo.courier.position.v1
* geo.geofence.v1
* geo.traffic.aggregate.v1
* geo.demand.aggregate.v1
* analytics.web.event.v1
* analytics.product.event.v1
* analytics.segment.changed.v1
* analytics.recommendation.event.v1
* analytics.forecast.updated.v1
* analytics.model.lifecycle.v1
* privacy.preferences.changed.v1
Définir pour chaque topic :
* Producteur.
* Consommateurs.
* Schéma.
* Clé de partition.
* Politique de rétention.
* ACL.
* Stratégie de versionnement.
* Niveau de confidentialité.
* Volume estimé.
* Gestion des erreurs.
* Stratégie de rejeu.
69. Contrat événementiel
Standardiser les métadonnées :
* eventId
* eventType
* eventVersion
* source
* aggregateId
* aggregateVersion
* occurredAt
* publishedAt
* correlationId
* causationId
* traceId
* organizationId lorsque pertinent
* payload
Ne pas inclure des données personnelles non nécessaires dans les événements.
Utiliser des références ou données minimisées.
Prévoir Schema Registry si compatible avec l'existant.
70. Fiabilité
Implémenter ou réutiliser :
* Transactional Outbox.
* Debezium lorsque justifié.
* Inbox Pattern.
* Idempotent Consumers.
* Retry Topics.
* Dead Letter Topics.
* Backpressure.
* Bounded concurrency.
* Event versioning.
* Ordonnancement par agrégat.
* Gestion des doublons.
* Gestion des événements obsolètes.
* Gestion des événements hors ordre.
* Sagas.
* Compensation.
* Reconciliation jobs.
Ne pas prétendre que Kafka garantit automatiquement l'exécution unique des écritures dans une base externe.
Garantir l'idempotence des effets métier.
71. Flux Order vers Delivery
Implémenter un parcours fiable :
1. Order demande un devis.
2. Delivery consulte Geolocation.
3. Geolocation fournit les distances, zones et ETA.
4. Delivery calcule et enregistre le devis.
5. Order affiche le tarif.
6. Le client confirme la commande.
7. Order valide le devis et les conditions métier.
8. Order publie l'événement approprié.
9. Delivery crée la ou les missions.
10. Market ou Order indique la disponibilité du colis.
11. Delivery déclenche le dispatching.
12. Le partenaire accepte.
13. Le livreur est affecté.
14. Le colis est récupéré.
15. La livraison est suivie.
16. La preuve est validée.
17. Delivery confirme la prestation.
18. Order actualise son état.
19. La rémunération partenaire est enregistrée.
20. Analytics reçoit les événements nécessaires.
Prévoir les échecs à chaque étape.
Ne pas créer de livraison en double lors d'un rejeu Kafka.
Prévoir la compensation si la commande est annulée ou si le devis n'est plus valide.
72. Responsabilités des services existants
Respecter les propriétaires actuels des données.
Proposition à vérifier lors de l'audit :
* Auth : identités techniques et authentification.
* User : comptes et profils utilisateurs.
* Market : produits, boutiques et commerçants.
* Order : commandes commerciales.
* Notification : communications.
* Media : fichiers et justificatifs.
* Platform : organisations et fonctionnalités de plateforme selon son périmètre réel.
* Interface : responsabilités existantes.
* Setting : paramètres transversaux.
* Gateway : exposition et routage.
* Security : politiques et contrôles de sécurité.
* Quotas : limitations et consommation.
* Delivery : orchestration logistique.
* Geolocation : intelligence spatiale.
* Analytics : intelligence décisionnelle.
Ne pas déplacer arbitrairement les responsabilités déjà établies.

PARTIE VII — BASES DE DONNÉES ET STOCKAGE
73. Delivery Database
Privilégier PostgreSQL avec R2DBC pour ses capacités transactionnelles, sauf contrainte existante justifiant un autre choix.
Prévoir les agrégats et tables nécessaires à :
* Partenaires.
* Agences.
* Contrats.
* Zones de couverture référencées.
* Capacités.
* Livreurs.
* Véhicules.
* Livraisons.
* Colis.
* Stops.
* Assignations.
* Offres.
* Devis.
* Règles tarifaires.
* Historiques.
* SLA.
* Évaluations.
* Pénalités.
* Bonus.
* Rémunérations.
* Règlements.
* Incidents.
* Litiges.
* Preuves.
* Intégrations.
* Webhooks.
* Outbox.
* Inbox.
* Audit.
Prévoir :
* Contraintes d'intégrité.
* Index.
* Unicité métier.
* Verrouillage optimiste.
* Transactions locales.
* Pagination.
* Migration.
* Sauvegarde.
* Archivage.
74. Geolocation Database
Privilégier PostgreSQL avec PostGIS.
Prévoir :
* Adresses.
* Points.
* Zones.
* Versions de zones.
* Polygones.
* Sessions de tracking.
* Historique professionnel nécessaire.
* Segments routiers référencés.
* Agrégats de trafic.
* Agrégats géographiques.
* Configurations des fournisseurs.
* Métadonnées cartographiques.
Utiliser :
* SRID adapté.
* Index GiST ou index spatiaux appropriés.
* Partitionnement temporel.
* Expiration des données.
* Requêtes spatiales efficaces.
* Agrégation H3.
* Cache Redis.
Évaluer la compatibilité R2DBC avec les types PostGIS.
Ne pas introduire une dépendance JDBC bloquante dans les flux réactifs sans isolation explicite.
75. Analytics Database
Privilégier ClickHouse pour les événements et agrégations analytiques.
Prévoir :
* Tables d'événements.
* Dimensions.
* Faits.
* Agrégats journaliers.
* Agrégats horaires.
* Agrégats géographiques.
* Vues matérialisées.
* Cohortes.
* Métriques de conversion.
* Résultats de segmentation.
* Résultats de recommandation.
* Prévisions.
* Métriques des modèles.
Prévoir PostgreSQL pour les configurations, définitions de métriques, expériences et métadonnées transactionnelles si nécessaire.
Redis peut être utilisé pour servir certains résultats pré-calculés.
Concevoir :
* Partitionnement.
* Ordering keys.
* TTL.
* Compression.
* Déduplication.
* Gestion des événements tardifs.
* Backfill.
* Recalculs.
* Contrôle de qualité.
* Réconciliation avec les sources métier.
Ne pas considérer ClickHouse comme une base transactionnelle de gestion des commandes ou des règlements.
76. Data Lake futur
Prévoir une évolution vers :
* Stockage objet.
* Parquet.
* Catalogage.
* Apache Iceberg lorsque nécessaire.
* Datasets versionnés.
* Historique analytique gouverné.
* Datasets d'entraînement.
Ne pas imposer cette infrastructure dès le lancement si ClickHouse répond suffisamment aux besoins.

PARTIE VIII — FRONTEND WEB
77. Principes
Analyser le frontend existant avant toute implémentation.
Respecter :
* Architecture actuelle.
* Framework existant.
* Design system.
* Composants.
* Gestion des états.
* Routage.
* Authentification.
* Autorisations.
* Gestion des erreurs.
* Internationalisation.
* Accessibilité.
* Responsive design.
* Conventions de formulaires.
Ne pas introduire un second framework frontend sans justification.
78. Interface client
Implémenter :
* Sélection de l'adresse.
* Sélection sur carte.
* Recherche de quartier.
* Géolocalisation volontaire.
* Vérification de couverture.
* Estimation des frais.
* Choix du mode de livraison.
* Consultation du devis.
* Confirmation.
* Suivi de livraison.
* ETA.
* Position autorisée du livreur.
* Historique des statuts.
* Notifications.
* Réception avec OTP.
* Évaluation multidimensionnelle.
* Réclamation.
* Retour de colis.
* Recommandations de produits.
* Recommandations de services.
* Boutiques proches.
* Gestion des préférences de personnalisation et confidentialité.
79. Interface commerçant
Implémenter :
* Commandes à préparer.
* Disponibilité des colis.
* Signalement de disponibilité.
* Consultation du partenaire affecté.
* Confirmation de collecte.
* Suivi des livraisons.
* Incidents.
* Retours.
* Statistiques.
* Analyses des produits.
* Opportunités commerciales.
* Recommandations de gestion.
80. Portail entreprise logistique
Implémenter :
* Tableau de bord.
* Gestion des agences.
* Gestion des livreurs.
* Gestion des véhicules.
* Gestion des zones.
* Déclaration de capacité.
* Offres de livraison.
* Acceptation et refus.
* Affectation des missions.
* Carte des livreurs en activité.
* Suivi des missions.
* Historique.
* Contrats.
* SLA.
* Performance.
* Évaluations.
* Pénalités.
* Bonus.
* Règlements.
* Relevés.
* Factures.
* Contestations.
* Incidents.
* Configuration API.
* Webhooks.
* Journal d'intégration.
81. Espace livreur
Créer une expérience web mobile-first.
Fonctionnalités :
* Connexion.
* Déclaration de disponibilité.
* Activation du suivi professionnel.
* Missions proposées.
* Missions acceptées.
* Informations de collecte.
* Informations de destination.
* Itinéraire.
* Appel ou contact autorisé.
* Confirmation de collecte.
* Changement de statut.
* Confirmation de remise.
* OTP.
* Signature.
* Photographie autorisée.
* Déclaration d'incident.
* Historique.
* Statistiques professionnelles.
* État de connexion.
* Fraîcheur GPS.
Prévoir un fonctionnement dégradé en cas de connexion instable.
82. Administration logistique
Implémenter un véritable centre de contrôle opérationnel.
Prévoir :
* Carte des missions.
* Carte des livreurs autorisés.
* Entreprises disponibles.
* Zones de couverture.
* Zones de forte demande agrégée.
* Missions en attente.
* Missions non affectées.
* Missions en retard.
* Missions échouées.
* Dispatching manuel.
* Réaffectation.
* Gestion des partenaires.
* Validation administrative.
* Gestion des contrats.
* Gestion des tarifs.
* Gestion des SLA.
* Gestion des pénalités.
* Gestion des bonus.
* Gestion des incidents.
* Gestion des règlements.
* Supervision des API partenaires.
* Supervision des fournisseurs géographiques.
83. Administration analytique
Créer une interface dédiée :
* Tableau de bord global.
* Product Analytics.
* Customer Analytics.
* Merchant Analytics.
* Logistics Analytics.
* Geo Analytics.
* Marketing Analytics.
* Segmentation.
* Recommandations.
* Prévisions.
* Expérimentations.
* Modèles.
* Qualité des données.
* Gouvernance.
* Exports.
* Alertes.
* Configuration des indicateurs.
Prévoir des visualisations :
* Graphiques temporels.
* Histogrammes.
* Cartes de chaleur.
* Entonnoirs.
* Cohortes.
* Tableaux.
* Comparaisons.
* Indicateurs.
* Matrices.
* Cartographies agrégées.

PARTIE IX — SÉCURITÉ, CONFIDENTIALITÉ ET GOUVERNANCE
84. Sécurité
Respecter les mécanismes existants.
Prévoir :
* Authentification.
* Autorisation fine.
* RBAC.
* ABAC lorsque nécessaire.
* Isolation multi-organisations.
* Service-to-service authentication.
* TLS.
* Chiffrement.
* Gestion des secrets.
* Rotation.
* Protection contre les rejeux.
* Validation stricte.
* Protection des API.
* Rate limiting.
* Quotas.
* Audit.
* Détection des accès anormaux.
* Protection contre IDOR/BOLA.
* Protection SSRF.
* Protection CSRF lorsque applicable.
* Protection XSS.
* Sécurisation des uploads.
* Sécurisation des webhooks.
Ne jamais faire confiance aux identifiants d'organisation transmis librement par un client.
Le périmètre d'accès doit être déterminé à partir du contexte authentifié et des politiques d'autorisation.
85. Protection des données personnelles
Prendre en compte la législation applicable, notamment les exigences maliennes relatives à la protection des données personnelles et les formalités pertinentes auprès de l'APDP.
Faire valider les finalités, bases légales, durées de conservation et éventuels transferts avant mise en production.
Prévoir :
* Registre des finalités.
* Gestion des préférences.
* Consentements lorsque nécessaires.
* Retrait.
* Minimisation.
* Pseudonymisation.
* Anonymisation.
* Droit d'accès.
* Rectification.
* Suppression lorsque applicable.
* Portabilité lorsque applicable.
* Audit des accès.
* Politiques de rétention.
* Propagation des suppressions.
* Protection des données de géolocalisation.
L'autorisation du navigateur n'est pas une autorisation générale de surveillance ou de profilage commercial.
Ne pas collecter de données de localisation client précises au-delà des besoins opérationnels clairement définis.
Ne pas revendre les positions individuelles ni les trajectoires personnelles.
86. Gouvernance analytique
Chaque catégorie de donnée doit avoir :
* Propriétaire.
* Source.
* Finalité.
* Classification.
* Niveau de confidentialité.
* Durée de conservation.
* Permissions.
* Règles d'agrégation.
* Règles d'export.
* Règles de suppression.
* Traçabilité.
Prévoir la propagation des retraits et suppressions dans les projections, caches, datasets et modèles lorsque applicable.
Ne pas confondre pseudonymisation et anonymisation.
Les exports analytiques destinés aux partenaires doivent rester limités aux données autorisées et agrégées.
87. Rétention
Proposer des durées adaptées aux différentes catégories :
* Positions opérationnelles actives.
* Positions professionnelles historiques.
* Événements analytiques.
* Agrégats.
* Preuves.
* Contrats.
* Écritures financières.
* Journaux techniques.
* Journaux d'audit.
* Données d'entraînement.
Ne pas définir une conservation illimitée par défaut.
Les durées doivent être configurables et justifiées.
Implémenter des tâches automatiques de purge et d'archivage.

PARTIE X — OBSERVABILITÉ, PERFORMANCE ET RÉSILIENCE
88. Observabilité
Réutiliser l'infrastructure existante.
Étendre :
* Métriques.
* Logs structurés.
* Traces distribuées.
* Correlation IDs.
* OpenTelemetry.
* Micrometer.
* Prometheus.
* Grafana.
* Alerting.
* Health checks.
* Readiness probes.
* Liveness probes.
* Dashboards.
* Runbooks.
Prévoir des métriques spécifiques :
* Durée du dispatching.
* Taux d'acceptation.
* Taux de réussite.
* Taux de retard.
* Violations SLA.
* Conflits d'affectation.
* Échecs de webhooks.
* Volume GPS.
* Fraîcheur GPS.
* Latence du routing.
* Erreurs des fournisseurs.
* Précision des ETA.
* Coût API.
* Kafka consumer lag.
* Retard analytique.
* Échecs de traitement.
* Qualité des données.
* Latence des recommandations.
* Taux de recommandations indisponibles.
* Drift des modèles.
* Écarts de rapprochement financier.
Éviter les labels de haute cardinalité contenant des identifiants individuels.
Ne jamais journaliser systématiquement des coordonnées GPS précises, tokens, secrets ou données personnelles.
89. Performance
Prévoir :
* Pagination.
* Batch processing.
* Backpressure.
* Bounded queues.
* Cache.
* Connection pooling.
* Indexation.
* Partitionnement.
* Agrégation.
* Pré-calcul.
* Projection.
* Requêtes efficaces.
* Timeouts.
* Limitation de concurrence.
* Compression.
* Réduction des payloads.
* Traitements asynchrones.
Les opérations analytiques lourdes ne doivent pas affecter les transactions opérationnelles.
Les calculs de recommandation complexes peuvent être pré-calculés ou mis en cache.
Les résultats doivent posséder une stratégie de fraîcheur.
90. SLO et objectifs
Définir des objectifs mesurables après étude du volume réel :
* Disponibilité.
* Latence des devis.
* Latence des routes.
* Latence des API partenaires.
* Temps de dispatching.
* Fraîcheur des positions.
* Fraîcheur analytique.
* Latence des recommandations.
* Retard Kafka.
* RPO.
* RTO.
Ne pas promettre des niveaux de performance non vérifiés.
Réaliser des benchmarks reproductibles.
91. Résilience
Prévoir les scénarios :
* Kafka indisponible.
* Redis indisponible.
* PostGIS indisponible.
* Valhalla indisponible.
* ClickHouse indisponible.
* Fournisseur externe indisponible.
* Partenaire indisponible.
* Perte de réseau du livreur.
* GPS obsolète.
* Événements dupliqués.
* Événements hors ordre.
* Défaillance des webhooks.
* Interruption d'une transaction.
* Redémarrage des services.
* Rejeu des événements.
* Échec de règlement.
* Erreur de modèle.
Une panne de l'Analytics Service ne doit pas empêcher les utilisateurs de commander ni les livreurs de terminer leurs missions.
Une panne du moteur de recommandation doit entraîner un fallback vers des recommandations simples ou l'absence de recommandations.
Une panne du trafic externe doit permettre une estimation dégradée.
Ne pas inventer une route, un tarif ou une position lorsqu'aucune donnée fiable n'est disponible.

PARTIE XI — TESTS ET QUALITÉ LOGICIELLE
92. Stratégie de tests
Implémenter ou adapter :
* Tests unitaires.
* Tests réactifs.
* Tests d'intégration.
* Tests de repository.
* Tests Kafka.
* Contract tests.
* Tests interservices.
* Tests de sécurité.
* Tests de concurrence.
* Tests d'idempotence.
* Tests de résilience.
* Tests frontend.
* Tests end-to-end.
* Tests de performance.
* Tests de charge.
* Tests de migration.
* Tests de reprise.
* Tests de confidentialité.
Utiliser les technologies déjà présentes, notamment StepVerifier et Testcontainers lorsqu'elles sont adaptées.
93. Scénarios logistiques obligatoires
Tester au minimum :
1. Inscription d'un partenaire.
2. Validation et activation.
3. Ajout d'une agence.
4. Ajout d'un livreur.
5. Ajout d'un véhicule.
6. Configuration des zones.
7. Configuration des tarifs.
8. Calcul d'un devis.
9. Expiration d'un devis.
10. Commande avec plusieurs livraisons.
11. Création idempotente d'une mission.
12. Affectation automatique.
13. Affectation manuelle.
14. Acceptation concurrente.
15. Refus d'une mission.
16. Expiration d'une offre.
17. Réaffectation.
18. Collecte.
19. Suivi.
20. Livraison.
21. Validation OTP.
22. Échec de livraison.
23. Retour de colis.
24. Annulation.
25. Évaluation.
26. Détection de violation SLA.
27. Contestation de pénalité.
28. Calcul de rémunération.
29. Règlement mensuel.
30. Prévention de double règlement.
31. Intégration partenaire API.
32. Échec et rejeu webhook.
94. Scénarios géographiques
Tester :
* Point valide.
* Point invalide.
* Point dans une zone.
* Point sur une frontière.
* Zones superposées.
* Calcul de distance.
* Calcul de route.
* Matrice.
* Recherche de proximité.
* Position obsolète.
* Position dupliquée.
* Position hors ordre.
* Perte de signal.
* Refus de géolocalisation.
* Retrait de permission.
* Panne fournisseur.
* Fallback.
* Données cartographiques incomplètes.
* Trafic insuffisamment fiable.
* Protection des positions.
95. Scénarios analytiques
Tester :
* Ingestion d'événement valide.
* Rejet d'événement invalide.
* Déduplication.
* Événement tardif.
* Agrégation horaire.
* Agrégation journalière.
* Cohortes.
* Entonnoirs.
* Segmentation RFM.
* Recommandations populaires.
* Recommandations similaires.
* Associations de produits.
* Cold start.
* Utilisateur non personnalisé.
* Produit indisponible.
* Nouvelle boutique.
* Prévisions.
* Détection d'anomalie.
* Versionnement des modèles.
* Rollback.
* Suppression des données.
* Isolation des organisations.
* Réconciliation des statistiques métier.
Créer des jeux de données synthétiques réalistes.
Ne pas utiliser des données personnelles réelles dans les fixtures de développement.
96. Tests de sécurité obligatoires
Vérifier notamment :
* Accès inter-organisations interdit.
* Accès à une mission non affectée interdit.
* Accès aux positions professionnelles non autorisées interdit.
* Accès aux preuves non autorisées interdit.
* Accès aux règlements d'un autre partenaire interdit.
* Escalade de privilège.
* Modification frauduleuse d'un statut.
* Rejeu d'une acceptation.
* Rejeu d'un webhook.
* Double paiement.
* Injection.
* Contournement des quotas.
* Fuite de données analytiques.
* Réidentification par agrégations insuffisantes.
* Accès après révocation.

PARTIE XII — INFRASTRUCTURE ET DÉPLOIEMENT
97. Infrastructure
Intégrer progressivement les composants nécessaires :
* Delivery Service.
* Geolocation Service.
* Analytics Service.
* PostgreSQL.
* PostGIS.
* Redis.
* Valhalla.
* Serveur de cartes ou PMTiles.
* Nominatim lorsque nécessaire.
* ClickHouse.
* Apache Superset lorsque nécessaire.
* Kafka Streams.
* VROOM lorsque nécessaire.
* Stockage objet existant ou futur.
Réutiliser les infrastructures déjà présentes.
Éviter les doublons Redis, Kafka, stockage objet et systèmes d'observabilité lorsque l'isolation existante permet leur réutilisation.
Maintenir une isolation logique, des droits dédiés et des budgets de ressources.
Prévoir :
* Dockerfiles.
* Images reproductibles.
* Versions épinglées.
* Configurations externes.
* Health checks.
* Réseaux.
* Volumes.
* Secrets.
* Profils.
* Migrations.
* Sauvegardes.
* Restauration.
* Documentation.
98. Maîtrise des coûts
Privilégier :
* Open source mature.
* Standards ouverts.
* Auto-hébergement lorsque économiquement pertinent.
* Cache autorisé.
* Pré-calcul.
* Traitement par lots.
* Compression.
* Réduction des dépendances.
* Mutualisation des composants techniques.
* Déploiement progressif.
Pour les fournisseurs externes, prévoir :
* Budget mensuel.
* Quotas.
* Coût par fonctionnalité.
* Coût par livraison.
* Coût par partenaire.
* Alertes de dépassement.
* Limites configurables.
* Fallback.
* Possibilité de remplacement.
Ne pas dépendre d'une API externe pour chaque position GPS, chaque recommandation ou chaque événement utilisateur.
Ne pas présenter l'auto-hébergement comme gratuit : calculer aussi les coûts d'exploitation, maintenance, stockage et supervision.
99. CI/CD
Respecter les workflows existants.
Prévoir :
* Compilation.
* Tests.
* Analyse statique.
* Vérification des contrats.
* Vérification des migrations.
* Vérification des dépendances.
* Analyse de sécurité.
* Construction des images.
* Tests d'intégration.
* Smoke tests.
* Déploiement contrôlé.
* Rollback.
* Vérification post-déploiement.
Ne pas déployer directement en production ni modifier des secrets réels sans autorisation explicite.
Ne pas supprimer les données ou volumes existants.

PARTIE XIII — PLAN D'IMPLÉMENTATION
100. Phase 0 — Audit et conception
Livrables :
* Rapport d'audit.
* Cartographie des services.
* Analyse d'impact.
* Architecture cible.
* Diagrammes C4.
* Domain models.
* Bounded contexts.
* Contrats interservices.
* Catalogue Kafka.
* Matrice des responsabilités.
* ADR.
* Analyse des risques.
* Stratégie de confidentialité.
* Plan de migration.
* Backlog priorisé.
101. Phase 1 — Fondations géographiques et logistiques
Implémenter :
* Infrastructure PostGIS.
* Cartographie web.
* Valhalla.
* Adaptateurs géographiques.
* Adresses.
* Zones.
* Routing.
* Matrices.
* Gestion des partenaires.
* Agences.
* Livreurs.
* Véhicules.
* Couverture.
* Capacités.
102. Phase 2 — Livraison et tarification
Implémenter :
* Modèle Delivery.
* Shipments.
* Parcels.
* Stops.
* Machine à états.
* Devis.
* Moteur tarifaire.
* Intégration Order.
* Intégration Market.
* Kafka.
* Notifications.
* Gestion des permissions.
103. Phase 3 — Dispatching et tracking
Implémenter :
* Dispatching multi-entreprises.
* Affectation des livreurs.
* Offres.
* Réservations.
* Réaffectations.
* Redis GEO.
* Tracking professionnel.
* SSE ou WebSocket.
* PWA livreur.
* Suivi client.
* Administration logistique.
104. Phase 4 — Qualité et finances
Implémenter :
* Contrats.
* SLA.
* Évaluations.
* Pénalités.
* Bonus.
* Incidents.
* Litiges.
* Preuves.
* Rémunérations.
* Règlements.
* Rapprochements.
105. Phase 5 — Intégration des entreprises externes
Implémenter :
* Partner API.
* OAuth2 ou mécanisme existant.
* Scopes.
* Quotas.
* Webhooks.
* Sandbox.
* Documentation OpenAPI.
* Portail développeur.
* Contract tests.
106. Phase 6 — Analytics Foundations
Les schémas d'événements analytiques doivent avoir été préparés dès la Phase 0.
Implémenter :
* Event Catalog.
* Collecte autorisée.
* Kafka Streams.
* ClickHouse.
* Validation.
* Déduplication.
* Qualité des données.
* Agrégations.
* Tableaux de bord fondamentaux.
* Product Analytics.
* Customer Analytics.
* Merchant Analytics.
* Logistics Analytics.
* Geographic Analytics.
107. Phase 7 — Recommandations et marketing
Implémenter :
* Popularity Based.
* Content-Based Filtering.
* Association Rules.
* RFM.
* Cohortes.
* Segmentation.
* Recommandations hybrides simples.
* Cold start.
* API de recommandation.
* Intégration frontend.
* Marketing Analytics.
* A/B Testing.
* Mesure de performance.
Introduire le collaborative filtering lorsque le volume d'interactions est suffisant.
108. Phase 8 — Intelligence avancée
Implémenter progressivement :
* Prévision de demande.
* CLV.
* Churn Prediction.
* Market Opportunity Scoring.
* Fleet Forecasting.
* Anomaly Detection.
* Traffic Intelligence.
* ETA historique.
* Optimisation de tournées.
* Recommendation Ranking.
* MLOps.
* Modèles ML évalués.
Les modèles avancés doivent disposer de critères de disponibilité des données et de validation avant activation.

PARTIE XIV — LIVRABLES ET EXIGENCES FINALES
109. Documentation obligatoire
Créer et maintenir :
* Architecture générale.
* Architecture de chaque service.
* Diagrammes C4.
* Diagrammes de séquence.
* Diagrammes de classes.
* Diagrammes de données.
* Machines à états.
* Catalogue des événements.
* Documentation OpenAPI.
* Documentation AsyncAPI lorsque pertinente.
* Documentation des intégrations partenaires.
* Documentation des algorithmes.
* Documentation des métriques.
* Documentation de sécurité.
* Documentation de confidentialité.
* Documentation d'exploitation.
* Documentation des tests.
* Documentation de déploiement.
* ADR.
* Runbooks.
* Guides de dépannage.
* Guides développeur.
110. Exigences sur le code
Le code doit être :
* Complet.
* Compilable.
* Testable.
* Maintenable.
* Documenté lorsque nécessaire.
* Compatible avec les conventions existantes.
* Réactif lorsque possible.
* Sécurisé.
* Modulaire.
* Observable.
* Résilient.
* Versionné.
* Déployable.
Ne pas introduire :
* TODO critiques abandonnés.
* Méthodes vides présentées comme fonctionnelles.
* Données fictives dans les flux de production.
* Secrets en dur.
* URLs en dur non justifiées.
* Règles financières en dur.
* Permissions contournées.
* Endpoints sans autorisation.
* Faux résultats analytiques.
* Algorithmes présentés comme entraînés sans données.
* Tests ignorés pour masquer des régressions.
Les données synthétiques sont autorisées dans les tests et environnements de démonstration uniquement.
111. Méthodologie d'exécution
Procéder par lots cohérents.
Pour chaque lot :
1. Analyser l'existant concerné.
2. Identifier les dépendances.
3. Définir les contrats.
4. Concevoir les modèles.
5. Implémenter les migrations.
6. Implémenter le domaine.
7. Implémenter les cas d'utilisation.
8. Implémenter les adaptateurs.
9. Implémenter les API.
10. Implémenter les événements.
11. Implémenter les autorisations.
12. Implémenter l'observabilité.
13. Implémenter le frontend nécessaire.
14. Implémenter les tests.
15. Exécuter les vérifications autorisées.
16. Documenter.
17. Présenter les fichiers modifiés.
18. Présenter les résultats.
19. Identifier les limitations.
20. Mettre à jour le backlog.
Ne pas déclarer un lot terminé lorsque des tests critiques échouent.
Ne pas effectuer de refactoring global non nécessaire.
Ne pas écraser les modifications existantes sans vérifier leur compatibilité.
112. Critères d'acceptation globaux
Le système doit permettre :
* L'intégration d'une entreprise logistique.
* La gestion de sa flotte.
* La gestion de ses livreurs.
* La définition de ses zones.
* La configuration de ses contrats.
* Le calcul des tarifs.
* La création des livraisons.
* Le dispatching multi-entreprises.
* Le tracking professionnel autorisé.
* La confirmation de remise.
* La mesure de qualité.
* Le calcul des SLA.
* La gestion des pénalités et bonus.
* Les rémunérations par livraison.
* Les règlements mensuels.
* L'intégration d'un système partenaire par API.
* La collecte d'événements analytiques gouvernée.
* Les statistiques géographiques.
* Les statistiques commerciales.
* Les recommandations de produits.
* Les recommandations de services.
* Les segmentations.
* Les prévisions lorsque les données sont suffisantes.
* Les interfaces web opérationnelles.
* La supervision.
* La sécurité.
* L'isolation des organisations.
* La résilience.
* Les tests.
* La documentation.
Chaque fonctionnalité doit posséder des critères d'acceptation vérifiables.
113. Consigne finale
Commence immédiatement par analyser le dépôt existant.
Ne te contente pas de reformuler ce cahier des charges.
Produis d'abord les décisions architecturales adaptées à l'existant, puis réalise l'implémentation par phases cohérentes.
Lorsque plusieurs solutions techniques sont possibles, privilégie :
1. La compatibilité avec notre architecture.
2. La robustesse.
3. La sécurité.
4. La protection des données.
5. La maintenabilité.
6. La performance.
7. La maîtrise des coûts.
8. La réduction des dépendances externes.
9. L'évolutivité.
Ne crée pas arbitrairement de nouvelles responsabilités dans les services existants.
Les trois piliers doivent rester clairement séparés :
* Delivery Service décide, tarifie, orchestre, affecte et contrôle les prestations logistiques.
* Geolocation Service localise, mesure, calcule, agrège spatialement et estime.
* Analytics Service observe les événements autorisés, analyse, recommande, prévoit et fournit des informations décisionnelles.
Les services opérationnels restent propriétaires des décisions métier et de leurs données.
L'Analytics Service ne doit jamais devenir une dépendance synchrone critique empêchant le fonctionnement de la marketplace.
Notre objectif final est de disposer d'une plateforme souveraine, intelligente, modulaire, multi-entreprises, économiquement viable et capable d'évoluer vers plusieurs millions d'utilisateurs, de commandes et d'événements, sous réserve d'un dimensionnement et de tests de charge appropriés.
Toute décision importante doit être documentée.
Toute fonctionnalité non implémentée doit être identifiée explicitement.
Toute limitation technique doit être signalée.
Toute affirmation de bon fonctionnement doit être appuyée par des vérifications réelles.
Commence par l'audit architectural et engage ensuite l'implémentation concrète.