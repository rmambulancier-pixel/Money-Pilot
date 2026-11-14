# MoneyPilot

Application Android native de gestion financière personnelle, en français, 100 % hors ligne.
Cible : Google Pixel 10 Pro XL (fonctionne sur Android 11 et plus).

Version actuelle : **0.2.0**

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
| Réseau | Aucune permission INTERNET dans le manifeste. |
| Base | Room + SQLCipher 4.6.1 (AES-256). |
| Clé de base | 32 octets aléatoires, chiffrés par une clé AES-GCM de l'Android Keystore (StrongBox si disponible). Pas d'EncryptedSharedPreferences (déprécié). |
| Sauvegarde Android | Désactivée (`allowBackup=false` + règles d'extraction vides). Une restauration Google ramènerait une clé inutilisable. |
| Sauvegarde utilisateur | Fichier `.mpbk` : PBKDF2-HMAC-SHA256 600 000 itérations, AES-256-GCM, en-tête authentifié, validation complète avant écriture. |
| Montants | Centimes entiers (`Long`), jamais de `Double`. |
| Clé perdue | L'application affiche une erreur et n'efface rien d'elle-même. |

## Compilation par GitHub Actions

Le workflow `.github/workflows/build-apk.yml` lance les tests unitaires, compile l'APK release signé et le publie en artefact.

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

AGP 8.7.3, Gradle 8.11.1, Kotlin 2.0.21, KSP 2.0.21-1.0.28, Compose BOM 2024.12.01, Room 2.6.1, SQLCipher 4.6.1, compileSdk 35, minSdk 30.
Ensemble volontairement figé et vérifié par compilation. Montée de versions prévue dans un jalon dédié.

## État de vérification

Vérifié :
- compilation debug et release (R8 activé) ;
- 25 tests unitaires (montants, moteur financier, chiffrement et validation des sauvegardes) ;
- lint Android : aucune erreur ;
- manifeste final : pas de permission INTERNET, sauvegarde Android désactivée ;
- signature de l'APK.

Non vérifié (pas d'appareil disponible lors du développement) :
- ouverture réelle de la base SQLCipher et du Keystore sur le Pixel ;
- invite biométrique ;
- écriture et relecture d'une sauvegarde via le sélecteur de fichiers.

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

- **v0.3** : partage de texte vers MoneyPilot (SMS bancaire, note) et scan de tickets par OCR ML Kit embarqué, toujours avec validation avant enregistrement.
- **v0.4** : statistiques, comparaisons mensuelles, export CSV, objectifs d'épargne.
- **v0.5** : assistant local. D'abord un analyseur déterministe des questions en français, puis un modèle via LiteRT-LM, limité à des outils en lecture seule appuyés sur `FinanceEngine`. Toute création d'opération proposée par l'assistant passe par l'écran de validation.
- **v1.0** : montée de versions, tests instrumentés sur appareil, audit final.
