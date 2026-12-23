# Échange MoneyPilot ↔ Étal (Vinted Assistant)

Contrat version 2 (preuves bancaires, Coffre#34), qui s'ajoute à la version 1 sans la changer. Le même texte se trouve dans les deux dépôts : `docs/echange-etal.md` (MoneyPilot) et
`docs/echange-moneypilot.md` (Étal). Toute évolution passe par une nouvelle version, lue en parallèle de l'ancienne.

## Principe

Les deux applications sont sur le même téléphone. Chacune publie un document JSON par un fournisseur de contenu
Android, en lecture seule, et lit celui de l'autre. Rien ne passe par internet.

| Sens | URI | Contenu |
|---|---|---|
| Étal → MoneyPilot | `content://fr.vintedassistant.mobile.echange/activite` | ventes, commandes fournisseurs, fournitures, stock |
| MoneyPilot → Étal | `content://app.moneypilot.echange/banque?depuis=AAAA-MM-JJ` | virements des plateformes, achats pour la revente (version 1) |
| MoneyPilot → Étal | `content://app.moneypilot.echange/mouvements?apres=N` | preuves bancaires des virements des plateformes (version 2) |

Le curseur a une ligne. Colonne `json` : le document. Côté MoneyPilot, colonne `etat` en plus : `ok`, `desactive`
(échange coupé par l'utilisateur, `json` vide) ou `indisponible` (base fermée).

## Sécurité

- Chaque fournisseur vérifie l'appelant : nom de paquet (`fr.vintedassistant.mobile`, `app.moneypilot`) et empreinte
  SHA-256 du certificat de signature (`PackageManager.hasSigningCertificate`). Tout autre appelant reçoit une
  `SecurityException`.
- MoneyPilot ne répond qu'après l'accord de l'utilisateur (« Relier Étal » sur l'accueil, ou Plus, Sécurité), et ne
  donne que les virements des plateformes de vente et les paiements classés « Achats pour la revente » : aucun solde,
  aucune autre opération.
- Étal ne donne ni titres, ni acheteurs, ni photos.
- Empreintes : MoneyPilot `C83F229DDEF599144FF4DB1AE285BA8E0115216FDC8463EDDB970EB021AD0CC0` (clé privée, hors dépôt) ;
  Étal `2D2CCBDE97AEA0B61FBAB26C09CAFAA6878E9581A0FD1F90FA58382C625517D2`. La clé d'Étal est versionnée dans un dépôt
  public : n'importe qui peut signer une application à son nom. Tant qu'elle n'est pas remplacée par une clé privée
  (rotation possible avec `apksigner --lineage`, sans réinstallation), n'installer Étal que depuis ses propres
  compilations.

## Document « activite » (Étal)

```json
{
  "version": 1, "app": "Étal", "genere": "2026-12-05T00:30:00+01:00",
  "ventes": [ {"id": 12, "date": "2026-11-12", "prix": 850, "frais": 0, "cout": 210, "emballage": 15, "plateforme": "Vinted"} ],
  "commandes": [ {"id": 3, "date": "2026-11-18", "fournisseur": "Nihaojewelry", "montant": 8699} ],
  "fournitures": [ {"id": 2, "date": "2026-11-21", "fournisseur": "Action", "montant": 500} ],
  "stock": {"pieces": 120, "valeurCout": 15400, "enLigne": 45}
}
```

- Montants en centimes, entiers. Dates `AAAA-MM-JJ`, heure de Paris.
- `ventes` : ventes non annulées. `date` absente si Étal ne la connaît pas. `plateforme` : `Vinted`, `eBay`,
  `Leboncoin`, `Depop`, `Opla`, `Vente directe`, `Autre`. `envoi` (facultatif, 0 par défaut) : envoi payé par le
  vendeur et non refacturé à l'acheteur. Les autres champs qu'Étal ajoute (bénéfice net, niveau) sont ignorés :
  MoneyPilot recalcule le bénéfice net avec ses propres réglages.
- `commandes.montant` : total payé (articles, port, frais), tel qu'Étal le connaît.
- `stock` : fiches en stock (brouillon, en ligne, réservée), leur coût d'achat, celles en ligne.

## Document « banque » (MoneyPilot)

```json
{
  "version": 1, "app": "MoneyPilot", "genere": "2026-12-05T00:30:00+01:00", "depuis": "2025-11-01",
  "versements": [ {"id": 1234, "date": "2026-12-03", "montant": 850, "plateforme": "Vinted", "libelle": "Mangopay Vinted"} ],
  "achats": [ {"id": 5678, "date": "2026-11-20", "montant": 8742, "libelle": "Nihaojewelry"} ]
}
```

- `versements` : rentrées dont le libellé cite Vinted ou Mangopay, eBay, Leboncoin ou Etsy, ou classées « Ventes ».
- `achats` : dépenses classées « Achats pour la revente » (montant positif).

## Document « mouvements » (MoneyPilot, version 2) : preuves bancaires

Une notification de plateforme ne prouve pas l'arrivée de l'argent. Ce document donne à Étal les mouvements bancaires
liés aux plateformes de vente, classés, pour rapprocher automatiquement les ventes de l'argent réellement reçu.
Même fournisseur de contenu, mêmes vérifications (paquet, certificat, accord de l'utilisateur), mêmes colonnes `json`
et `etat`. Le document « banque » (version 1) reste servi tel quel : Étal peut lire l'un, l'autre ou les deux.

```json
{
  "version": 2, "app": "MoneyPilot", "genere": "2026-12-05T00:30:00+01:00", "journal": "1764891000000", "apres": 0, "dernierSeq": 3,
  "reprise": false, "suite": false,
  "evenements": [
    {"seq": 1, "type": "nouveau", "id": 1234, "mouvement": {"id": 1234, "date": "2026-12-03", "montant": 1250, "sens": "entree",
      "plateforme": "Vinted", "nature": "vente", "confiance": "haute", "libelle": "Mangopay Vinted"}},
    {"seq": 2, "type": "nouveau", "id": 1240, "mouvement": {"id": 1240, "date": "2026-12-04", "montant": 6000, "sens": "entree",
      "nature": "vente", "confiance": "basse", "raison": "plusieurs plateformes citées (Vinted, eBay)", "libelle": "Virement Vinted eBay"}},
    {"seq": 3, "type": "correction", "id": 1234, "remplace": 1, "raison": "classement modifié", "mouvement": {"id": 1234,
      "date": "2026-12-03", "montant": 1250, "sens": "entree", "plateforme": "Vinted", "nature": "remboursement", "confiance": "haute",
      "libelle": "Mangopay Vinted"}}
  ],
  "totaux": [
    {"plateforme": "Indéterminée", "mois": "2026-12", "recu": 6000, "ventes": 1, "mouvements": 1, "dernierId": 1240, "dernierSeq": 2},
    {"plateforme": "Vinted", "mois": "2026-12", "recu": 0, "ventes": 0, "mouvements": 1, "dernierId": 1234, "dernierSeq": 3}
  ]
}
```

Lecture :
- `apres` : numéro du dernier événement déjà traité par Étal (0 la première fois). La réponse donne les événements
  suivants, 500 au plus, dans l'ordre ; `suite` vrai : relire avec `apres` = le dernier `seq` reçu. `dernierSeq` : dernier
  numéro du journal. Étal conserve le dernier `seq` traité.
- `journal` : identifiant du journal (vide tant qu'il est vide). Étal le conserve avec le dernier `seq`. S'il change, ou
  si `reprise` est vrai (`apres` plus grand que `dernierSeq`), les numéros ont recommencé (base effacée, réinstallation,
  nouveau téléphone) : Étal oublie son dernier `seq`, relit depuis `apres=0` et refait son rapprochement.
- Les champs inconnus sont à ignorer : le contrat pourra s'enrichir sans changer de version.

Événements (journal des transmissions, à numéros croissants, jamais réécrit ni effacé) :
- `nouveau` : premier envoi d'un mouvement. Il n'y en a jamais deux pour le même `id`.
- `correction` : le classement d'un mouvement déjà transmis a changé (plateforme, nature, sens, montant, date ou
  confiance), ou un mouvement retiré est revenu. `remplace` : `seq` de l'événement précédent de ce mouvement.
  Étal annule ou ajuste son rapprochement. Un libellé mieux nettoyé ne vaut pas correction.
- `retrait` : le mouvement a été supprimé dans MoneyPilot ou n'a plus de rapport avec une plateforme ; pas de
  `mouvement`, `remplace` cite l'événement précédent. Un mouvement qui sort seulement de la fenêtre de 13 mois ne
  produit rien.

Mouvement :
- `id` : identifiant stable de l'opération dans MoneyPilot (le même que dans `versements` de la version 1 ; conservé
  par les sauvegardes). Clé de déduplication côté Étal.
- `date` : date de l'opération bancaire, `AAAA-MM-JJ`. `montant` : centimes, toujours positif. `sens` : `entree` ou
  `sortie`.
- `plateforme` : `Vinted` (libellé Vinted ou Mangopay), `eBay` (dont eBay S.à r.l.), `Depop`, `Opla`, `Leboncoin`
  (ou Adevinta), `Etsy`. Absente quand elle est ambiguë (plusieurs plateformes citées, ou opération classée « Ventes »
  sans plateforme dans le libellé) : MoneyPilot ne la devine pas.
- `nature` : `vente` (virement de vente reçu), `remboursement`, `annulation` (virement annulé ou rejeté), `frais`
  (frais, commission, mise en avant), `test` (entrée de moins de 1 €, vérification de compte), `inconnu` (paiement à
  une plateforme sans mention : achat ou frais).
- `confiance` : `haute`, `moyenne` (Mangopay sans mention de Vinted ; test de plus de 10 centimes sans mention de
  vérification) ou `basse` (plateforme ambiguë, nature inconnue). `raison` explique toute confiance qui n'est pas
  haute.
- `libelle` : libellé nettoyé (nom du payeur), sans numéro de cinq chiffres ou plus (références, comptes).

Totaux de contrôle (`totaux`), par plateforme (`Indéterminée` pour une plateforme ambiguë) et par mois de réception,
calculés sur le dernier état transmis de chaque mouvement non retiré : `recu` (somme des ventes reçues, centimes),
`ventes` (leur nombre), `mouvements` (tous les mouvements, toutes natures), `dernierId` et `dernierSeq` (dernier
mouvement transmis du groupe). Étal compare `recu` aux ventes qu'il a marquées reçues.

Ce qui n'est jamais transmis : solde, IBAN ou numéro de compte, opérations sans rapport avec une plateforme de vente,
transferts entre comptes, opérations supprimées.

Côté MoneyPilot, le journal est la table `etal_journal` (migration 3 → 4, additive ; copie de la base avant la
migration, `moneypilot.db.avant-v4`). Il est mis à jour à chaque lecture du document par Étal.

## Ce que chacun en fait

MoneyPilot :
- un paiement bancaire qui règle une commande ou une fourniture d'Étal (fournisseur cité dans le libellé, du jour de la
  commande à 7 jours après, montant à 25 % près ; sinon montant exact) passe en « Achats pour la revente » : il sort
  des budgets du foyer ;
- « Gagner plus » montre les ventes de l'année par plateforme, la marge après pièces, frais et emballages, le stock,
  et le seuil de déclaration des plateformes (30 ventes ou 2 000 € par an et par plateforme : Vinted, eBay,
  Leboncoin, Depop, Opla) ;
- la Boutique calcule le bénéfice net de chaque vente, toutes charges comprises : prix − coût − frais − envoi non
  refacturé − emballage − cotisations (12,4 % par prudence, 9,3 % avec l'ACRE la première année) − impôt (0 par
  défaut). Vert au-dessus de 62 %, orange de 60 à 62 % inclus, rouge sous 60 %, comparés sur les montants exacts ;
- à chaque lecture d'Étal (ouverture de l'app, vérification toutes les 8 heures), une vente des 30 derniers jours ou
  le mois en cours en orange ou en rouge déclenche une notification immédiate, une seule fois par niveau ; le vert
  ne notifie pas et efface le souvenir, pour qu'une rechute alerte de nouveau.

Étal (carte « Banque (MoneyPilot) » du tableau de bord) :
- virements arrivés en banque ce mois-ci, par plateforme ;
- ventes pas encore virées sur un compte (porte-monnaie de la plateforme, ou dépensées sur la plateforme) ;
- achats de stock payés mais absents d'Étal, à enregistrer ;
- commandes dont le montant débité diffère (change, frais).

## Ligne résumé (Étal et Centre)

`content://app.moneypilot.resume/ligne` : un curseur d'une ligne, colonne `json`, contrat version 1. Exemple
(valeurs inventées) :

```json
{ "version": 1, "genere": "2026-12-09T14:05:00+01:00",
  "principal": "18 €/j sûr · 420 € jusqu'au 31 déc.", "statut": "tient au rythme habituel", "ton": "normal",
  "donneesDu": "2026-12-09T12:30:00+01:00",
  "details": [ {"libelle": "Échéance", "valeur": "31 décembre", "ton": "normal"} ] }
```

- `principal` : 36 caractères au plus. L'échéance est le dernier jour compté : la veille de la paie attendue (la fin du
  mois si les mois sont réglés sur le calendrier). Montants arrondis à l'euro inférieur.
- `statut` : si le reste tient au rythme habituel du foyer. Jamais d'heure ni de durée.
- `ton` : `normal`, `orange` (juste, ou paie en retard), `rouge` (ne tient pas), `gris` (aucun chiffre).
- `genere` : heure de la réponse.
- `donneesDu` (facultatif) : dernière synchronisation bancaire réussie, la plus ancienne s'il y a plusieurs comptes. Omis
  si aucun compte n'est relié ou si l'un d'eux n'a encore jamais été lu.
- `details` (facultatif, Centre seulement, dix au plus) : échéance, total des prélèvements déduits et date du prochain,
  total des autres dépenses déduites (dépenses à prévoir et paiements notés dans Coffre, sans nom ni date),
  date du salaire attendu, marge de sécurité, date à sec au rythme habituel, synchronisation de chaque compte. Jamais de
  nom de compte, de banque ou de marchand, jamais de solde : ces détails se lisent sans le verrouillage de MoneyPilot.
  Une information inconnue est omise.

Lecteurs autorisés, paquet et certificat SHA-256 vérifiés :

- Étal, `fr.vintedassistant.mobile`, `2D2CCBDE97AEA0B61FBAB26C09CAFAA6878E9581A0FD1F90FA58382C625517D2`,
  si l'échange avec Étal est actif ;
- Centre, `fr.centre.app`, `C67076FD165E1AE765CA0247A96CB2677C80CC564584C7105E153B48F1CADF49`, si le lien avec
  Centre est actif (par défaut).

Quand le titre, le ton ou la date des données change (et seulement alors), MoneyPilot envoie
`sendBroadcast(Intent("fr.centre.app.action.REFRESH").setPackage("fr.centre.app"))`, sans aucune donnée, si Centre est
installé avec le bon certificat. La vérification a lieu à chaque redessin des widgets : synchro bancaire, paiement en
direct, sortie de l'app, changement de réglage, vérification toutes les 8 heures. Une base pas encore ouverte (après
redémarrage) ne déclenche pas de diffusion.
