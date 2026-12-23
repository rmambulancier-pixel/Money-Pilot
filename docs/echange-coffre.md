# Ce que MoneyPilot lit dans Coffre (contrat version 1)

Le contrat fait foi dans le dépôt Coffre, `docs/echange-applications.md`. Ici : ce que MoneyPilot en fait. Lecture seule, sur
le téléphone, sans Internet. MoneyPilot n'écrit rien dans Coffre et ne lui demande rien d'autre.

## Conditions, vérifiées à chaque lecture

- Lien activé des deux côtés : dans Coffre (Réglages, « Autres applications », coupé au départ) et dans MoneyPilot (Plus,
  Sécurité, « Lien avec Coffre », actif par défaut).
- Paquet `fr.coffre.app`, déclaré dans `<queries>`, signé par
  `2C43DE4BA441EBEF96C6F1A0510B83CB6B49C9B6E06A696D179991DB99402A9F`, et fournisseur `fr.coffre.app.echange` tenu par ce paquet.
- Lecture hors du fil principal : Coffre fermé met plusieurs secondes à répondre. Sans réponse correcte, un second essai deux
  secondes plus tard.

| Situation | Ce que fait MoneyPilot |
|---|---|
| Réponse en version 1 | remplace toute la liste des paiements : un paiement disparu est fait ou supprimé |
| `SecurityException` | dit que le lien est coupé dans Coffre, vide la liste |
| Coffre absent, mal signé ou trop ancien | le dit, vide la liste |
| Réponse illisible ou autre version | garde la dernière liste, réessaie à la lecture suivante |

Lectures : à l'ouverture de MoneyPilot (au plus toutes les 15 minutes), à l'ouverture d'Échéances (au plus toutes les
5 minutes), à chaque vérification de fond (8 heures), et à la demande dans Sécurité.

## `content://fr.coffre.app.echange/paiements`

```json
{"version":1,"genere":"2026-12-23T07:00:00+01:00","paiements":[{"cle":"coffre-31","jour":"2027-01-03","libelle":"Facture d'électricité","montantCentimes":8420,"devise":"EUR"}]}
```

- Aucun solde n'est touché, aucune opération n'est créée. La ligne s'affiche avec « Coffre » pour source.
- `montantCentimes` absent, nul, négatif, ou dans une autre monnaie que l'euro : montant inconnu, la ligne est montrée et jamais
  comptée.
- Même dépense qu'un prélèvement attendu à 7 jours près (montant à 2 % près, ou nom commun et montant à 25 % près) : une seule
  ligne, celle de Coffre, au montant exact, sur le compte habituel du prélèvement. Sinon, aucun compte n'est deviné.
- Opération bancaire du même montant au centime dans les 15 jours d'avant (et, pour un montant rond, un nom commun) : « passé en
  banque le…, à cocher dans Coffre », plus compté.
- En retard : compté 31 jours, puis seulement montré.
- Au-delà de 31 jours : pas au calendrier, mais préparé dans « À prévoir », sauf si un prélèvement mensuel connu le couvre.
- « Ne plus compter » écarte la ligne dans MoneyPilot seulement ; Échéances permet de la recompter.

## `content://fr.coffre.app.echange/documents`

Seul le genre `releve` est lu. `uri` doit être de la forme `content://fr.coffre.app.echange/document/<numéro>`.

- Rien n'est importé tout seul : l'utilisateur choisit un relevé dans « Importer un relevé », puis valide l'aperçu habituel, qui
  reconnaît les opérations déjà présentes.
- Le document est lu en mémoire (25 Mo au plus), aussitôt, et refusé si son empreinte n'est pas `sha256`. Aucune copie en clair
  n'est écrite.
- L'empreinte est retenue quand l'aperçu est validé, quand tout est déjà dans MoneyPilot, ou quand l'utilisateur l'écarte ; un
  relevé traité reste consultable à la demande.
