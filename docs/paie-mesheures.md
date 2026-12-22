# Net attendu lu dans MesHeures (contrat version 1, copie du document de MesHeures-Neuf)

MesHeures publie, en lecture seule, le net attendu de ses derniers relevés terminés ; MoneyPilot le compare aux
virements de salaire reçus. Rien ne sort du téléphone.

- Adresse : `content://com.mesheures.app.resume/paie`, curseur d'une ligne, colonne `json`.
- Lecteur unique : MoneyPilot, paquet `app.moneypilot`, certificat SHA-256
  `C83F229DDEF599144FF4DB1AE285BA8E0115216FDC8463EDDB970EB021AD0CC0` (vérifié par `hasSigningCertificate`). Étal et
  Centre gardent la seule ligne `ligne` ; MoneyPilot n'y a pas accès.
- Côté MoneyPilot : la lecture vérifie que `com.mesheures.app` est signé par le certificat de MesHeures
  `8DA22D7BACBE5D2E71380E22A04E01EB8CF5488A890AAD66E6C400D8E4AA7AEA`.

```json
{ "version": 1, "genere": "2026-12-22T11:00:00+01:00",
  "releves": [
    { "debut": "2026-11-10", "fin": "2026-12-07", "netAttenduCents": 181234, "source": "estimation" },
    { "debut": "2026-10-13", "fin": "2026-11-09", "netAttenduCents": 176512, "source": "bulletin" } ] }
```

- `releves` : les 3 derniers relevés terminés au plus, du plus récent au plus ancien. Un relevé sans heure saisie
  n'est pas publié (aucun salaire de base inventé).
- `netAttenduCents` : net payé du bulletin quand il est importé (`source` = `bulletin`, il fait foi), sinon total versé
  estimé de l'écran Paie (`source` = `estimation`).
- Pas de brut, d'heures, d'écart ni de créance : MesHeures garde le détail par mécanisme ; MoneyPilot constate un
  écart entre attendu et reçu, sans le classer.
- Champs inconnus à ignorer ; version 1 tant que le sens des champs ne change pas.

## Côté MoneyPilot

- Lecture à l'ouverture de l'app, à l'écran Plan du mois et à chaque vérification de fond, si le lien avec MesHeures
  est actif (Plus, Sécurité, actif par défaut) et si `com.mesheures.app` porte le bon certificat.
- Rattachement : un relevé reçoit les versements de l'employeur (catégorie Salaire, 100 € et plus) arrivés dans les
  28 jours qui suivent sa fin. Écart de 1 € au plus : « versé conforme au bulletin » (ou à l'estimation), ce qui ne dit rien de la justesse du bulletin : elle se suit dans les Écarts de MesHeures. Fenêtre ouverte : « versement attendu ». Fenêtre
  close et écart : « écart constaté, non classé », alerte (à surveiller si l'attendu vient du bulletin, pour info s'il
  vient de l'estimation). Jamais présenté comme une créance ; le détail par mécanisme reste dans MesHeures.
