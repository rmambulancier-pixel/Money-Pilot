# MoneyPilot

Application Android native de gestion financière personnelle, en français, 100 % hors ligne.
Cible : Google Pixel 10 Pro XL (fonctionne sur Android 11 et plus).

Version actuelle : **0.24.1**

## Corrections de la v0.24.1

- IA du téléphone : « NullPointerException » de la 0.20.0 à la 0.24.0. En réduisant l'app, l'outil de compilation (AGP 9) retirait le constructeur d'une classe que la bibliothèque de Google crée par son nom. Il est maintenant gardé.
- Une erreur interne de l'app ne renvoie plus vers le Play Store ; sa cause figure dans « Signaler un problème ».
- `scripts/verifier-apk.py` contrôle, dans l'APK final, que chaque classe créée par son nom a gardé son constructeur. Il s'exécute avant tout dépôt et dans la compilation de secours.

## Nouveautés de la v0.24.0 (à prévoir, et Coffre)

- « À prévoir » (Plus, Planifier ; Budget du foyer ; accueil) : ce qui tombe à une date connue sans revenir tous les mois, comme Noël, les anniversaires, la rentrée, le vétérinaire ou une assurance payée à l'année. MoneyPilot calcule le plus petit montant à mettre de côté à chaque paie pour payer chaque dépense à sa date, dit ce que cela demande par semaine, et montre l'année mois par mois. L'épargne compte comme réserve, ou non, au choix.
- D'ici la paie, une dépense prévue est retirée de ce qu'il reste, une seule fois, sauf la part que l'épargne couvre. Le Plan du mois propose de mettre de côté ce qu'elles demandent, sans dépasser ce que permet le rythme habituel.
- Rien n'est inventé : les propositions viennent du foyer saisi (nombre de personnes, enfants, animaux) et des grosses factures passées une seule fois en douze mois, avec leur montant réel ; c'est à l'utilisateur d'ajouter celles qui reviendront. Une dépense annuelle passée est reportée à l'année suivante ; pour une facture, le paiement au même marchand suffit.
- Rappels deux semaines avant, puis trois jours avant. Sur l'écran verrouillé : « Budget du foyer », rien d'autre.
- Coffre (2.1 et plus, `docs/echange-coffre.md`), si l'utilisateur active le lien dans Coffre : ses paiements à faire entrent dans les 31 prochains jours et dans ce qu'il reste, sans toucher aux soldes ni créer d'opération. Une dépense déjà attendue au même moment n'est comptée qu'une fois, au montant exact de Coffre. Sans montant, elle est montrée, jamais comptée ; déjà passée en banque, elle est signalée à cocher dans Coffre.
- « Importer un relevé » propose les relevés de compte rangés dans Coffre, avec l'aperçu habituel. L'empreinte du fichier évite de proposer deux fois le même.
- Échéances : dépenses prévues dans les 31 prochains jours ; « Reste à payer » du mois en cours compte tout ce qui est attendu d'ici la paie, et plus seulement les échéances saisies ; un prélèvement écarté par erreur se recompte d'un geste. « Prochaines échéances ? » répond avec la même liste.
- « Effacer toutes les données » efface aussi les réglages qui les décrivaient (plan du mois, foyer, prélèvements écartés).
- Base en version 5 : deux tables ajoutées (`planned_expenses`, `coffre_payments`), rien d'autre ne change ; copie automatique de la base avant la migration (`moneypilot.db.avant-v5`). Une base passée en version 5 ne s'ouvre plus avec une version antérieure de MoneyPilot. Les dépenses à prévoir sont dans la sauvegarde chiffrée.

## Nouveautés de la v0.23.0 (prélèvements mieux comptés)

- Contrats du foyer (logement, énergie, télécom, assurances, crédits, impôts) reconnus tous comptes courants réunis et montant par montant : deux voitures chez le même assureur, deux forfaits chez le même opérateur, un loyer passé d'un compte à l'autre ou un libellé écrit dans un autre ordre sont maintenant comptés dans ce qu'il reste. Un passage en avance vaut pour le mois suivant, une facture double règle le mois manqué, une échéance saisie ne couvre que le contrat de son montant.
- « Possible en plus » (Budget du foyer) : prélèvement revenu sur le compte et pas repayé, facture jamais passée chez un marchand qui a déjà rattrapé un mois par une facture double, contrat qui peut tomber avant la paie. Signalés avec leur raison, jamais déduits, et dits dès l'accueil quand ils changent la conclusion. Alerte quand un prélèvement revient sur le compte. « Ignorer » n'écarte que ce signalement.
- Semaine habituelle : moyenne des semaines du milieu, une fois écartés le quart le plus cher et le quart le moins cher. Semaine économe : moyenne du quart le moins cher, un niveau vraiment vécu. Après un dépassement, la semaine garde de quoi finir, pris sur ce qui reste jusqu'à la paie.
- « Pour tenir » ne promet plus d'argent qui n'existe pas : les petits achats ne sont proposés que s'il reste de quoi en faire, le réassort déjà payé n'est plus chiffré. En plus : ventes pas encore virées (Étal) et acompte sur salaire, avec le texte de la demande à relire et à envoyer soi-même.
- Compte commun reconnu aussi par le nom que lui donne la banque. Un virement entre deux comptes courants du foyer n'est jamais compté comme un prélèvement.
- Échéances et Plan du mois : noms courts, date et compte sur une ligne, actions dans un menu. Marge en double corrigée en haut des sous-écrans.

## Nouveautés de la v0.22.0 (budget du foyer)

- Budget du foyer (Plus, Planifier ; touche la carte de l'accueil) : enveloppe de la semaine, ce qu'il reste jusqu'à la paie, enveloppes des semaines suivantes, et un verdict : ça tient, serré, ne tient pas, avec la date où l'argent s'arrête au rythme habituel. Le rythme est mesuré sur les 12 dernières semaines : semaine habituelle et semaine économe, hors prélèvements, épargne, voyages et boutique.
- Quand ça ne tient pas : ce qui peut aider, chiffré (abonnements avant la paie, épargne disponible, petits achats, réassort de la boutique).
- Habitudes des dernières paies, vie courante semaine par semaine, et ce que MoneyPilot ne voit pas (compte non relié, allocations absentes, dépenses des enfants ou des animaux jamais classées). La composition du foyer se saisit dans l'écran : des nombres seulement, gardés sur le téléphone et dans la sauvegarde chiffrée.
- Une notification par période de paie quand l'argent ne tiendra pas, une seconde seulement si la situation s'aggrave ; point de la semaine le lundi, désactivable. Sur l'écran verrouillé : « Budget du foyer », rien d'autre. Les montants des titres des autres notifications y sont masqués.
- Partage de la semaine avec l'autre adulte par le partage d'Android : un texte sans libellé ni solde de compte, jamais envoyé par l'app.
- Un seul calcul pour l'accueil, le plan du mois, les widgets, Centre, les questions et l'IA du téléphone. Les prélèvements repérés sont déduits partout. Les virements seulement repérés dans l'historique ne sont plus comptés d'avance, seulement signalés. Ce qui restait avant la paie n'est gardé de côté que s'il dépasse une semaine de vie et n'est pas nécessaire pour tenir.
- Plan du mois : la couleur suit le verdict (un montant positif mais intenable n'est plus en vert) ; l'épargne proposée ne dépasse plus ce qu'il resterait en vivant au rythme habituel.
- Questions : « Est-ce que ça tient jusqu'à la paie ? », « Il reste combien cette semaine ? ».
- Ligne pour Centre et Étal (toujours version 1, `docs/echange-etal.md`) : l'échéance est dans le titre, 36 caractères au plus ; le statut ne porte plus d'heure ; `donneesDu` donne la plus ancienne des dernières synchronisations bancaires réussies ; `details`, dix au plus, pour Centre seul. Le signal REFRESH n'est envoyé que si le titre, le ton ou la date des données change.
- Widget compact : statut au-dessus, titre sur toute la largeur.

## Nouveautés de la v0.21.3

- Prélèvements repérés : un achat en magasin qui revient chaque mois n'est plus pris pour un prélèvement (catégorie d'achats courants, plusieurs passages par mois ou jours dispersés). Bouton « Ignorer » dans Échéances et dans le Plan du mois pour écarter définitivement un mouvement repéré à tort.
- Plan du mois : une paie versée en plusieurs fois (solde puis complément, 10 jours au plus) est additionnée : « Paie du 3/12 au 9/12 : 2 versements ».

## Nouveautés de la v0.21.2

- Salaire attendu : « conforme au net du bulletin » (et non « conforme à le net du bulletin »), état « versé conforme au bulletin ». « Conforme » dit seulement que la banque a versé ce que dit le bulletin ; la justesse du bulletin se suit dans les Écarts de MesHeures.

## Nouveautés de la v0.21.1

- Plan du mois accessible à tout moment : entrée dans Plus, Planifier, et tuile permanente sur l'accueil. Le plan peut être posé ou refait sur le dernier salaire reçu des 35 derniers jours.

## Nouveautés de la v0.21.0 (MoneyPilot 1.0, lot B)

- Plan du mois, le jour de la paie (notification, tuile d'accueil, écran « Plan du mois ») : argent des comptes courants, rentrées attendues, prélèvements jusqu'à la prochaine paie (échéances saisies et repérées), épargne réglable par 10 €, vie courante et montant par jour. Une fois validé : vie courante restante, par jour, et épargne réellement versée.
- Salaire attendu lu dans MesHeures (40.2 et plus) et comparé aux virements de l'employeur : reçu, versement attendu, ou écart constaté non classé (le détail par mécanisme reste dans MesHeures). Contrat : `docs/paie-mesheures.md`. Interrupteur « Lien avec MesHeures » dans Plus, Sécurité.

## Nouveautés de la v0.20.0 (MoneyPilot 1.0, lot A)

- Échéances : nouvelle section « 31 prochains jours » sur les comptes courants, avec les échéances saisies et les prélèvements habituels repérés tout seuls dans l'historique (même libellé chaque mois, montant stable), un bouton pour en faire une échéance, et les retards de 5 jours au plus.
- Alerte urgente, compte par compte, quand un prélèvement des 3 prochains jours trouvera le compte sans assez d'argent (un compte Revolut le rejetterait) ; une rentrée attendue ne compte qu'à partir du lendemain.
- Socle : AGP 9.5, Gradle 9.6, Kotlin 2.5, Compose 2026.12, Room 2.8, SQLCipher 4.22 (compatibilité binaire vérifiée), compilation contre Android 17 (37.2), comportement Android inchangé (cible 35).
- Compilation de l'APK signé uniquement à la main, avec le tag de la version.

## Nouveautés de la v0.19.0

- Preuve bancaire des virements des plateformes pour Étal (contrat version 2 de `docs/echange-etal.md`, `content://app.moneypilot.echange/mouvements`) : vente reçue, remboursement, annulation, frais, test de quelques centimes ou mouvement inconnu, avec niveau de confiance ; Vinted (Mangopay), eBay (eBay S.à r.l.), Depop, Opla, Leboncoin. Journal des transmissions : jamais deux fois « nouveau », corrections explicites, totaux de contrôle par plateforme et par mois. Ni solde, ni IBAN, ni opération sans rapport.
- Base en version 4 (table `etal_journal` ajoutée, rien d'autre ne change) ; copie automatique et atomique de la base avant la migration (`moneypilot.db.avant-v4`, jamais effacée) ; si la copie échoue, la base n'est pas migrée.
- Identifiant de journal et indicateur de reprise : après une base effacée ou un nouveau téléphone, Étal sait qu'il doit tout relire.
- Attention : une base passée en version 4 ne s'ouvre plus avec une version antérieure de MoneyPilot.

## Nouveautés de la v0.18.0

- Centre (application du centre de commandement) peut lire la ligne résumé `content://app.moneypilot.resume/ligne`, comme Étal, qui reste autorisé : paquet `fr.centre.app` et certificat vérifiés, lecture seule, format inchangé (version 1), calcul toujours fait dans MoneyPilot.
- Quand la ligne change (montant, ton, fin de période ; pas l'heure de calcul), MoneyPilot envoie à Centre seul la diffusion vide `fr.centre.app.action.REFRESH` pour qu'il la relise.
- Plus, Sécurité : interrupteur « Lien avec Centre », actif par défaut ; coupé, Centre lit une ligne grise « lien avec Centre coupé ».

## Nouveautés de la v0.17.0

- Boutique : bénéfice net toutes charges comprises, par vente, pour le mois et pour l'année, calculé sur les ventes reçues d'Étal (coût, frais, envoi non refacturé, emballage, cotisations, impôt). Vert au-dessus de 62 %, orange de 60 à 62 %, rouge sous 60 %.
- Notification immédiate quand une vente récente ou le mois passe en orange ou en rouge, une fois par niveau ; le tap ouvre la Boutique.
- Cotisations comptées à 12,4 % par prudence, ACRE à 9,3 % la première année (interrupteur dans la Boutique), impôt à zéro par défaut.
- Seuil de déclaration des plateformes suivi pour Vinted, eBay, Leboncoin, Depop et Opla : 30 ventes ou 2 000 € par an.

## Nouveautés de la v0.16.0

- Centre de commandement d'Étal : MoneyPilot publie sa ligne (`content://app.moneypilot.resume/ligne`, contrat version 1 de `docs/centre-commandement.md` d'Étal), lisible par Étal seul (paquet et certificat vérifiés), en lecture seule : montant sûr par jour et disponible jusqu'à la fin de la période, arrondis à l'euro inférieur. Sans calcul possible, une ligne grise sans montant : échange avec Étal coupé, montants masqués, base fermée, aucun compte.
- Widget compact 4 × 1 « MoneyPilot : compact », aligné sur ceux d'Étal et de MesHeures : fond Terre nuit, libellé sable, texte blanc, état coloré à droite.

## Nouveautés de la v0.14.3

- Analyse de la boutique par l'IA du téléphone : réponse limitée à 256 jetons, la limite de Gemini Nano (la demande en réclamait 320 et était refusée).

## Nouveautés de la v0.14.2

- Boutique : « Pas pour la boutique » sur un achat (cadeau pour les enfants chez le même fournisseur) le sort de la boutique pour de bon ; l'échange ne le remet plus.
- Réassort payé mais pas encore livré (Étal) : affiché dans le stock et pris en compte pour la date de rupture.

## Nouveautés de la v0.14.1

- Boutique : tous les paiements à un fournisseur de stock d'Étal (Nihaojewelry…) comptent comme achats pour la revente, y compris un port payé à part ou une commande absente d'Étal ; les magasins généralistes (Action, Amazon…) seulement quand ils correspondent à une commande. Les commandes d'Étal payées hors banque comptent aussi.

## Nouveautés de la v0.14.0

- Rubrique « Boutique » (Plus, et tuile de l'accueil) : l'activité Étal gérée comme une petite entreprise. Marge du mois, trésorerie de la boutique (virements reçus moins achats payés), argent pas encore viré par les plateformes ; ventes, chiffre, marge, panier moyen, marge par pièce.
- Graphiques : ventes et achats sur 12 mois avec la courbe de marge ; projection sur 6 mois avec sa fourchette (lissage exponentiel amorti, calculé sur le téléphone) ; trésorerie cumulée ; stock et part en ligne ; plateformes et seuil de déclaration.
- Conseils chiffrés : réassort avant rupture, stock dormant, marge serrée, argent à virer, retour de trésorerie, dépendance à une plateforme, mois au-dessus ou en dessous de la moyenne. Analyse stratégique par l'IA du téléphone (Gemini Nano, rien ne sort de l'appareil).
- « Si tu déclares l'activité » : simulation micro-entreprise vente de marchandises (cotisations 12,4 %, versement libératoire 1 %, ACRE), sur l'année et sur 12 mois projetés.

## Nouveautés de la v0.13.0

- Épargne, placements et espèces ne s'affichent plus jamais en négatif. Le solde de l'épargne est reconstitué à partir des virements ; les intérêts, que la banque ne transmet pas, manquaient : quand on retire tout, intérêts compris, le solde passait sous zéro. Le solde de départ est relevé du strict nécessaire, à partir du dernier solde saisi. Nouveau : « Solde réel aujourd'hui » dans la fiche d'un compte non relié, pour le recaler sur la banque.
- « À venir » : une échéance passée mais pas encore prélevée est annoncée comme telle (« prévu hier, pas encore passé »).
- Échange avec Étal (Vinted Assistant), sur le téléphone, après accord (« Relier Étal » dans « À faire », ou Plus, Sécurité) : les paiements du stock passent en « Achats pour la revente » et sortent des budgets du foyer ; « Gagner plus » montre les ventes par plateforme, la marge, le stock et le seuil de déclaration. Étal reçoit les virements des plateformes et les achats pour la revente, rien d'autre. Contrat : `docs/echange-etal.md`.

## Nouveautés de la v0.12.1

- Paie en deux fois : le règlement du début de mois ouvre la période, l'avance du milieu de mois est reconnue à part (jour et montant habituels) et comptée dans le reste à vivre tant qu'elle n'est pas arrivée. Les versements de l'employeur arrivés sans catégorie sont classés en salaire. Prochaine paie annoncée sur sa fenêtre habituelle (« entre le 2 et le 6 »).
- Paiements en direct : une demande d'argent, un paiement seulement programmé ou une offre de données ne sont plus comptés ; une notification reçue deux fois ne compte qu'une fois ; une ligne fausse se retire d'un appui.
- Budgets lisibles : dépense inhabituelle signalée (« dont Assurance auto 180,00 €, inhabituel : sans lui, dans les clous »), plafond sous l'habitude signalé avec un ajustement en un geste.
- Remboursements à rattacher, proposés dans « À faire » : date citée dans le libellé (frais remboursés par l'employeur, y compris deux péages ensemble), même marchand, mot « remboursement » ou montant au centime près. Rattaché, le remboursement vient en déduction de la dépense.
- Petits virements du même jour vers l'épargne (arrondis) regroupés en une ligne dans les opérations.
- « Gagner plus » : tes ventes en ligne réelles (virements « Ventes »), meilleur mois, et le seuil de 30 ventes ou 2 000 € par an au-delà duquel la plateforme transmet les ventes au fisc.
- Capture d'écran longue : chaque élément de liste porte le fond de l'écran. Tuiles de l'accueil à hauteur de leur contenu (plus de texte coupé). Icônes de catégorie par début de mot (Cadeaux et Beauté n'ont plus l'icône de l'énergie). Un placement ne s'affiche plus en négatif.

## Nouveautés de la v0.12.0

- Accueil refait : une carte principale (montant sûr), des tuiles « À voir » à faire défiler, une liste « À faire », l'anneau des dépenses depuis la paie, les comptes en cartes, les 3 prochaines échéances. Le reste vit dans les écrans dédiés.
- Montant sûr unique (SafeToSpend), partagé par l'accueil, le widget et « Par jour ? » : le plus bas entre le budget de la période et la trésorerie (comptes − échéances jusqu'à la paie − paiements pas encore passés). Paie en retard ou à moins de 4 jours : total à tenir au lieu d'un montant par jour. Revenus épuisés : réserve affichée telle quelle.
- Images : icône et couleur par catégorie (icônes Material étendues), avatars des marchands, illustrations originales (portefeuille, tirelire, bouclier, cible, ticket).
- Budgets en cartes avec un trait d'avancement de la période ; opérations avec icônes, en-têtes de jour et total du jour ; seules les rentrées sont colorées.
- Capture d'écran longue d'Android : fond explicite des listes (texte clair sur fond blanc auparavant).

## Nouveautés de la v0.11.0

- Import des relevés PDF Revolut (compte courant, compte joint, compte d'épargne avec intérêts, comptes enfants) : texte lu sur le téléphone (pdfbox-android), sens de chaque opération déduit du solde ligne à ligne, contrôle ouverture + opérations = clôture, opérations renvoyées ignorées.
- Nouveau logo (un « M » qui monte et finit en flèche), icône monochrome pour Android, icône de notification.
- Alertes : carte compacte sur l'accueil et page dédiée (urgent, à surveiller, pour info) avec actions.
- Notifications : canaux séparés (urgent, à surveiller, nouvelles opérations, bilans), détail des nouvelles opérations, seules les nouvelles alertes sont notifiées, rien de lisible sur l'écran verrouillé.
- Échéances : un magasin fréquenté chaque mois n'est plus proposé comme échéance ; les échéances douteuses sont signalées ; libellés nettoyés (références de facture, codes).

## Nouveautés de la v0.10.0

- Économies (Plus → Économies, et carte sur l'accueil) : pistes chiffrées tirées des opérations (doublons d'abonnement, frais bancaires, hausses de prix, catégories au-dessus de ton meilleur niveau, petites dépenses fréquentes), mise de côté (arrondi à l'euro, argent qui dort, matelas de sécurité) et pistes pour gagner plus (remboursements santé, prime d'activité, revente, cashback).
- Saisie et édition : sélection multiple par appui long (catégorie ou corbeille en lot), duplication, remboursement lié à une dépense (déduit de sa catégorie), raccourcis sur l'icône (Dépense, Revenu, Économies), widget de saisie.
- Exports : classeur Excel (.xlsx : opérations, par mois, par catégorie) et rapport PDF d'une période.
- Performances : prévision calculée une seule fois pour tous les écrans, après stabilisation des données ; libellés normalisés mis en cache ; rangement hors du fil d'affichage.
- Le « Par jour ? », les budgets demandés à la barre de saisie, le widget et les alertes suivent le cycle de paie.

## Nouveautés de la v0.9.0

- Mois aligné sur la paie : détection des dates de salaire, cycle de paie à paie (ou jour fixe, ou mois civil) dans Plus → Mois et paie. Accueil, opérations, budgets, échéances, stats et alertes suivent le cycle ; le coach et le bilan restent en mois civils.
- Nouveau design : palette de marque fixe (clair et sombre), cartes arrondies, grande carte « sûr à dépenser » avec avancement du cycle et dépenses des 7 derniers jours, menu Plus en quatre rubriques.
- Rendu des écrans sans téléphone (Robolectric + Roborazzi) : `./gradlew testDebugUnitTest --tests '*ScreensTest*' -Pscreens=true [-Pdark=true]`, images dans `app/build/screens/`, données fictives.

## Nouveautés de la v0.3

- **Saisie rapide** au clavier ou à la voix : « 12,50 courses Carrefour hier », « essence 60 », « salaire 2100 ». Un brouillon pré-rempli (montant, date, catégorie devinée) s'ouvre : rien n'est enregistré sans validation.
- **Questions en français** dans la même barre : dépenses par période ou catégorie, budgets restants, reste à vivre, montant sûr par jour, soldes, principales dépenses, comparaison au mois précédent à date égale, échéances. Réponses calculées par le moteur local ; une question non comprise reçoit des exemples, jamais une réponse inventée.
- **Partage vers MoneyPilot** : un SMS bancaire (« Votre compte a été débité de 45,90 EUR… ») ou une note partagée devient un brouillon.
- **Statistiques** semaine / mois / année : histogramme, évolution vs période précédente, moyenne par jour, entrées / sorties / épargné et taux d'épargne, répartition par catégorie avec évolution.
- **Bilan du mois** en cartes : dépenses vs mois précédent, épargne, premier poste, plus forte hausse et baisse, plus grosse dépense, budgets respectés, besoins / envies.
- **Sûr à dépenser par jour** sur l'accueil (reste à vivre prévu ÷ jours restants).
- **Besoins / envies** : chaque catégorie de dépense est classée (modifiable).
- **Objectifs d'épargne** : suivi d'un livret ou de sommes saisies, montant mensuel nécessaire pour tenir la date.
- **Import de relevés OFX et CSV** (formats des banques françaises, Windows-1252 et UTF-8) avec détection des lignes déjà importées et des doublons probables avec une saisie manuelle (rapprochement).
- **Catégorisation automatique** : mots-clés français intégrés + règles apprises à chaque correction (visibles et supprimables).
- **Connexion bancaire optionnelle via Enable Banking** (voir plus bas).

## Ce que fait la v0.2

- Tableau de bord : disponible (hors épargne), total, revenus et dépenses du mois, reste à vivre constaté et prévu, prochaines échéances, budgets à surveiller, principales dépenses.
- Opérations : dépenses et revenus avec catégorie, portefeuille, date, note. Filtre par portefeuille, navigation par mois.
- Portefeuilles multiples (courant, espèces, épargne, autre), solde de départ, archivage.
- Virements internes en partie double : deux lignes liées, jamais comptés en revenu ou dépense.
- Budgets mensuels par catégorie avec jauges.
- Échéances récurrentes (loyer, abonnements, crédits avec date de fin, salaire). Elles alimentent le prévisionnel et ne créent une opération réelle que sur confirmation.
- Catégories modifiables (ajout, renommage, archivage).
- Corbeille : toute suppression est réversible jusqu'à suppression définitive.
- Sauvegarde et restauration chiffrées par mot de passe, avec aperçu avant restauration.
- Verrouillage par empreinte, visage ou code, masquage de l'écran (captures et applications récentes).

## Sécurité

| Point | Choix |
| --- | --- |
| Réseau | Permission INTERNET utilisée uniquement par la connexion bancaire optionnelle (api.enablebanking.com et pages de la banque). HTTPS obligatoire, certificats système seulement. Aucune donnée vers une IA. |
| Base | Room + SQLCipher 4.6.1 (AES-256). |
| Clé de base | 32 octets aléatoires, chiffrés par une clé AES-GCM de l'Android Keystore (StrongBox si disponible). Pas d'EncryptedSharedPreferences (déprécié). |
| Sauvegarde Android | Désactivée (`allowBackup=false` + règles d'extraction vides). Une restauration Google ramènerait une clé inutilisable. |
| Sauvegarde utilisateur | Fichier `.mpbk` : PBKDF2-HMAC-SHA256 600 000 itérations, AES-256-GCM, en-tête authentifié, validation complète avant écriture. |
| Montants | Centimes entiers (`Long`), jamais de `Double`. |
| Clé perdue | L'application affiche une erreur et n'efface rien d'elle-même. |

## Connexion bancaire (Enable Banking)

En France, lire ses comptes depuis une application passe obligatoirement par un prestataire agréé DSP2. MoneyPilot utilise Enable Banking en **mode comptes personnels** : vous créez votre propre application chez eux, sans contrat ni serveur, et seuls les comptes que vous avez liés dans leur portail sont accessibles.

1. Créez un compte sur enablebanking.com et enregistrez une application en environnement **Production**.
2. Déclarez comme adresse de retour : `https://localhost/moneypilot/callback` (MoneyPilot intercepte cette adresse, elle n'est jamais chargée).
3. Liez vos comptes bancaires dans le portail (activation en mode restreint).
4. Téléchargez la clé privée `.pem` et notez l'Application ID.
5. Dans MoneyPilot : Plus → Connexion bancaire → saisissez l'ID, choisissez la clé, enregistrez. La clé est conservée chiffrée par la puce de sécurité ; le fichier peut ensuite être supprimé.
6. Choisissez votre banque, authentifiez-vous sur sa page, associez chaque compte à un portefeuille.
7. « Synchroniser » ouvre l'aperçu d'import : rien n'est enregistré sans validation. Le solde annoncé par la banque est comparé à celui de MoneyPilot.

Au quotidien (v0.3.1) : synchronisation automatique à l'ouverture (au plus toutes les 6 h, désactivable), nouvelles opérations enregistrées et catégorisées directement, doublons probables mis de côté pour vérification, virements entre vos comptes reliés reconnus automatiquement (les deux libellés doivent indiquer un virement), rappel 14 jours avant l'expiration de l'accès et renouvellement en un geste. Une opération peut aussi être transformée à la main en virement (« C'est un virement entre mes comptes »).

Limites connues : accès valable jusqu'à 180 jours selon la banque, puis renouvellement ; environ 4 synchronisations par jour chez beaucoup de banques ; historique de 90 jours au premier passage.

## Compilation par GitHub Actions

Le workflow `.github/workflows/build-apk.yml` se lance uniquement à la main, après accord explicite.

- Voie normale : l'APK est compilé et testé hors de GitHub, non signé, puis déposé sur une branche de transport par `scripts/deposer-apk.sh`. GitHub contrôle le fichier (SHA-256 annoncé, commit, paquet, version, absence de signature), le signe, vérifie le certificat, publie la version et supprime la branche. Moins d'une minute attendue.
- Secours : sans `sha256`, GitHub compile et signe tout, en 5 à 7 minutes.

La clé ne sort jamais des secrets GitHub.

### Signature (à faire une seule fois)

Tous les APK doivent être signés avec **la même clé**, sinon Android refuse la mise à jour et il faut désinstaller, ce qui efface la base.

Dans le dépôt GitHub : *Settings → Secrets and variables → Actions → New repository secret*, créer :

| Secret | Valeur |
| --- | --- |
| `MP_KEYSTORE_BASE64` | contenu du fichier `keystore-base64.txt` fourni |
| `MP_KEYSTORE_PASSWORD` | mot de passe fourni |
| `MP_KEY_ALIAS` | `moneypilot` |
| `MP_KEY_PASSWORD` | même mot de passe |

Sans ces secrets, le workflow s'arrête volontairement en erreur.
Conservez le fichier `.jks` et son mot de passe hors du téléphone : sans eux, aucune mise à jour ne pourra s'installer par-dessus la version actuelle.

### Compilation locale

```
# keystore.properties à la racine (jamais commité) :
storeFile=/chemin/moneypilot-release.jks
storePassword=...
keyAlias=moneypilot
keyPassword=...

./gradlew testDebugUnitTest assembleRelease
```

Le build debug a l'identifiant `app.moneypilot.debug` : il s'installe à côté de la version normale, avec sa propre base, pour tester sans risque.

## Architecture

```
app/src/main/java/app/moneypilot/
├── domain/          Money (saisie et format), FinanceEngine (tous les calculs, fonctions pures)
├── data/db/         Entités, DAO, AppDatabase (Room + SQLCipher)
├── data/security/   DbKeyManager (clé de base protégée par le Keystore)
├── data/backup/     Format et chiffrement des sauvegardes, validation
├── data/Repository  Toutes les écritures (règles de signe, transactions SQL)
└── ui/              ViewModel, écrans Compose, composants
```

Règle centrale : **tout chiffre affiché vient de `FinanceEngine`**. L'assistant IA prévu plus tard appellera ces mêmes fonctions et ne calculera jamais lui-même.

Le schéma de base est exporté dans `app/schemas/`. Toute évolution passera par une migration Room écrite et testée, jamais par une destruction de la base.

## Versions

AGP 8.7.3, Gradle 8.11.1, Kotlin 2.1.21, KSP 2.1.21-2.0.2, Compose BOM 2024.12.01, Room 2.6.1, SQLCipher 4.6.1, compileSdk 35, minSdk 30.
Ensemble volontairement figé et vérifié par compilation. Montée de versions prévue dans un jalon dédié.

## État de vérification

Vérifié :
- compilation debug et release (R8 activé) ;
- 60 tests unitaires (montants, moteur financier, sauvegardes v1 et v2, saisie rapide, questions, statistiques, bilan, objectifs, import OFX/CSV, doublons, client Enable Banking avec JWT RS256 vérifié et pagination simulée) ;
- migration de base 1 → 2 rejouée sur SQLite et comparée au schéma attendu ;
- lint Android : aucune erreur ;
- manifeste final : sauvegarde Android désactivée, trafic en clair interdit ;
- signature de l'APK.

Non vérifié (pas d'appareil disponible lors du développement) :
- ouverture réelle de la base SQLCipher et du Keystore sur le Pixel ;
- invite biométrique ;
- écriture et relecture d'une sauvegarde via le sélecteur de fichiers ;
- connexion réelle à Enable Banking et à une banque (impossible sans vos identifiants) ;
- dictée vocale ;
- import d'un vrai fichier de votre banque (les formats testés sont représentatifs, pas exhaustifs).

Voir la checklist ci-dessous.

## Checklist de premier essai sur le Pixel

1. Installer l'APK, ouvrir, se déverrouiller.
2. Créer une dépense, un revenu, un virement Courant → Épargne. Vérifier les soldes.
3. Forcer l'arrêt de l'app (Paramètres → Applications), rouvrir : les données sont là.
4. Créer une échéance « Loyer », la marquer payée : elle passe en « réglée ».
5. Supprimer une opération, la restaurer depuis la corbeille.
6. Faire une sauvegarde, puis la restaurer : l'aperçu doit afficher les bons chiffres.
7. Installer une deuxième fois le même APK par-dessus : les données doivent rester.

Ne saisissez vos vraies données qu'après l'étape 6 réussie.

## Feuille de route

- **v0.4** : scan de tickets par OCR ML Kit embarqué, conversion d'une paire dépense/revenu en virement, export CSV, synchronisation planifiée.
- **v0.5** : assistant local. D'abord un analyseur déterministe des questions en français, puis un modèle via LiteRT-LM, limité à des outils en lecture seule appuyés sur `FinanceEngine`. Toute création d'opération proposée par l'assistant passe par l'écran de validation.
- **v1.0** : montée de versions, tests instrumentés sur appareil, audit final.
