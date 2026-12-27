package app.moneypilot.data

import androidx.room.withTransaction
import app.moneypilot.data.backup.BackupContent
import app.moneypilot.data.backup.BackupCrypto
import app.moneypilot.data.backup.BackupFile
import app.moneypilot.data.backup.BackupMapper
import app.moneypilot.data.db.AppDatabase
import app.moneypilot.data.db.BankLinkEntity
import app.moneypilot.data.db.BudgetEntity
import app.moneypilot.data.db.CategoryRuleEntity
import app.moneypilot.data.db.CoffrePaymentEntity
import app.moneypilot.data.db.GoalEntity
import app.moneypilot.data.db.PlannedExpenseEntity
import app.moneypilot.data.db.CategoryEntity
import app.moneypilot.data.db.EtalJournalEntity
import app.moneypilot.data.db.RecurringRuleEntity
import app.moneypilot.data.db.TransactionEntity
import app.moneypilot.data.db.WalletEntity
import app.moneypilot.domain.Categorizer
import app.moneypilot.domain.Echange
import app.moneypilot.domain.Preuves
import app.moneypilot.domain.Text
import app.moneypilot.domain.TxKind
import app.moneypilot.domain.importing.ImportPlanner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.UUID

/**
 * Point d'entrée unique pour toutes les écritures.
 * Les règles de signe et de cohérence sont appliquées ICI, pas dans l'interface.
 */
class Repository(private val db: AppDatabase) {

    val wallets = db.wallets().observeAll()
    val categories = db.categories().observeAll()
    val transactions = db.transactions().observeActive()
    val deletedTransactions = db.transactions().observeDeleted()
    val budgets = db.budgets().observeAll()
    val rules = db.rules().observeAll()
    val goals = db.goals().observeAll()
    val categoryRules = db.categoryRules().observeAll()
    val bankLinks = db.bankLinks().observeAll()
    val liveOps = db.liveOps().observeRecent()

    /** Enregistre une notification Revolut lue sur le téléphone (ignorée si la même vient d'arriver : mise à jour de notification). */
    suspend fun recordLiveOp(raw: String, parsed: app.moneypilot.domain.LiveOps.Parsed?, now: Long = System.currentTimeMillis()): Boolean {
        val text = raw.take(200)
        val recent = db.liveOps().since(now - 10 * 60_000L)
        if (recent.any { it.raw == text && now - it.postedAt < 3 * 60_000L }) return false
        // Même paiement notifié une deuxième fois (mise à jour de la notification, rappel) : déjà enregistré.
        if (parsed != null && recent.any { it.parsed && it.amountCents == parsed.amountCents &&
                Text.fold(app.moneypilot.domain.LiveOps.splitAccount(it.label).second) == Text.fold(parsed.label) }) return false
        db.liveOps().deleteBefore(now - 30L * 86_400_000)
        val label = parsed?.let { (it.account?.let { a -> a.replaceFirstChar { c -> c.uppercase() } + " · " } ?: "") + it.label } ?: ""
        db.liveOps().insert(app.moneypilot.data.db.LiveOpEntity(postedAt = now, amountCents = parsed?.amountCents ?: 0, label = label, raw = text, parsed = parsed != null))
        return parsed != null
    }

    /** Relit les notifications déjà enregistrées avec l'analyse à jour (corrige les erreurs des versions précédentes). */
    /** Empreinte des données (et de la version : une mise à jour relance le rangement une fois, avec ses nouvelles règles). */
    suspend fun dataSignature(): String = "v${app.moneypilot.BuildConfig.VERSION_CODE}:" + db.transactions().signature() + ":" +
        db.categories().getAll().size + ":" + db.rules().getAll().size

    suspend fun reparseLiveOps(): Int {
        var n = 0
        db.liveOps().getAll().forEach { op ->
            // Publicités et alertes enregistrées par les versions précédentes : effacées.
            if (!app.moneypilot.domain.LiveOps.worthKeeping(op.raw, null)) { db.liveOps().delete(op.id); n++; return@forEach }
            val p = app.moneypilot.domain.LiveOps.parse(op.raw, null)
            val amount = p?.amountCents ?: 0
            val label = p?.let { (it.account?.let { a -> a.replaceFirstChar { c -> c.uppercase() } + " · " } ?: "") + it.label } ?: ""
            if (amount != op.amountCents || (p != null) != op.parsed || label != op.label) { db.liveOps().updateParse(op.id, amount, label, p != null); n++ }
        }
        return n
    }

    suspend fun deleteLiveOp(id: Long) = db.liveOps().delete(id)
    suspend fun clearLiveOps() = db.liveOps().deleteAll()
    suspend fun liveOpsSince(since: Long) = db.liveOps().since(since)

    fun close() = db.close()

    // ---------- Opérations (revenus / dépenses) ----------

    /**
     * Crée ou modifie un revenu ou une dépense.
     * [amountCents] est toujours POSITIF en entrée ; le signe est appliqué selon [kind].
     */
    suspend fun saveIncomeOrExpense(
        id: Long?,
        kind: TxKind,
        walletId: Long,
        amountCents: Long,
        categoryId: Long?,
        label: String,
        note: String,
        date: LocalDate,
        recurringRuleId: Long? = null,
        /** Remboursement lié : dépense positive, déduite de sa catégorie. */
        refund: Boolean = false,
    ) {
        require(kind != TxKind.TRANSFER) { "Utiliser saveTransfer pour un virement" }
        require(amountCents > 0) { "Montant strictement positif attendu" }
        val signed = if (kind == TxKind.EXPENSE && !refund) -amountCents else amountCents
        val now = System.currentTimeMillis()
        if (id == null) {
            db.transactions().insert(
                TransactionEntity(
                    walletId = walletId, amountCents = signed, kind = kind, categoryId = categoryId,
                    label = label.trim(), note = note.trim(), dateEpochDay = date.toEpochDay(),
                    recurringRuleId = recurringRuleId, createdAt = now, updatedAt = now,
                )
            )
        } else {
            val old = db.transactions().getById(id) ?: return
            db.transactions().update(
                old.copy(
                    walletId = walletId, amountCents = signed, kind = kind, categoryId = categoryId,
                    label = label.trim(), note = note.trim(), dateEpochDay = date.toEpochDay(), updatedAt = now,
                )
            )
        }
        if (categoryId != null) learnCategory(label, categoryId)
    }

    // ---------- Catégorisation apprise ----------

    /** Mémorise « ce marchand → cette catégorie » pour les saisies et imports suivants. */
    suspend fun learnCategory(label: String, categoryId: Long) {
        val key = Text.merchantKey(label)
        if (key.length < 3) return
        val existing = db.categoryRules().byPattern(key)
        if (existing?.categoryId == categoryId) return
        db.categoryRules().upsert(CategoryRuleEntity(id = existing?.id ?: 0, pattern = key, categoryId = categoryId))
        categorizeMerchant(key, categoryId)
    }

    suspend fun deleteCategoryRule(id: Long) = db.categoryRules().delete(id)

    /** Catégories ajoutées après la création de la base (versions récentes). */
    suspend fun ensureDefaultCategories() {
        val existing = db.categories().getAll().map { it.name to it.kind }.toSet()
        listOf(
            CategoryEntity(name = "Frais bancaires", kind = app.moneypilot.domain.CategoryKind.EXPENSE, essential = true),
            CategoryEntity(name = "Virements envoyés", kind = app.moneypilot.domain.CategoryKind.EXPENSE),
            CategoryEntity(name = "Virements reçus", kind = app.moneypilot.domain.CategoryKind.INCOME),
            CategoryEntity(name = "Intérêts et placements", kind = app.moneypilot.domain.CategoryKind.INCOME),
            CategoryEntity(name = app.moneypilot.domain.Insights.SAVINGS_CATEGORY, kind = app.moneypilot.domain.CategoryKind.EXPENSE),
            CategoryEntity(name = "Retraits d'espèces", kind = app.moneypilot.domain.CategoryKind.EXPENSE),
            CategoryEntity(name = "Restaurants et sorties", kind = app.moneypilot.domain.CategoryKind.EXPENSE),
            CategoryEntity(name = "Voyages", kind = app.moneypilot.domain.CategoryKind.EXPENSE),
            CategoryEntity(name = "Maison et bricolage", kind = app.moneypilot.domain.CategoryKind.EXPENSE),
            CategoryEntity(name = "Beauté et bien-être", kind = app.moneypilot.domain.CategoryKind.EXPENSE),
            CategoryEntity(name = "Enfants et famille", kind = app.moneypilot.domain.CategoryKind.EXPENSE, essential = true),
            CategoryEntity(name = "Animaux", kind = app.moneypilot.domain.CategoryKind.EXPENSE),
            CategoryEntity(name = "Éducation et formation", kind = app.moneypilot.domain.CategoryKind.EXPENSE),
            CategoryEntity(name = "Dons", kind = app.moneypilot.domain.CategoryKind.EXPENSE),
            // Stock acheté pour être revendu (Étal) : hors budgets du foyer.
            CategoryEntity(name = app.moneypilot.domain.Echange.RESALE_CATEGORY, kind = app.moneypilot.domain.CategoryKind.EXPENSE),
        ).filter { (it.name to it.kind) !in existing }.forEach { db.categories().insert(it) }
    }

    /** Applique une catégorie à toutes les opérations sans catégorie du même marchand, et retient la règle. */
    suspend fun categorizeMerchant(merchantKey: String, categoryId: Long): Int = db.withTransaction {
        val cat = db.categories().getAll().firstOrNull { it.id == categoryId } ?: return@withTransaction 0
        val expense = cat.kind == app.moneypilot.domain.CategoryKind.EXPENSE
        val targets = db.transactions().getAll().filter {
            it.deletedAt == null && it.categoryId == null && it.kind == (if (expense) TxKind.EXPENSE else TxKind.INCOME) &&
                Text.merchantKey(it.label) == merchantKey
        }
        val now = System.currentTimeMillis()
        targets.forEach { db.transactions().update(it.copy(categoryId = categoryId, updatedAt = now)) }
        if (merchantKey.length >= 3) {
            val existing = db.categoryRules().byPattern(merchantKey)
            db.categoryRules().upsert(CategoryRuleEntity(id = existing?.id ?: 0, pattern = merchantKey, categoryId = categoryId))
        }
        targets.size
    }

    /**
     * Classe précisément les opérations d'un groupe « À catégoriser » (par identifiants, sans recalcul de clé)
     * et retient la règle pour les suivantes, y compris pour les libellés faits de codes.
     */
    suspend fun categorizeGroup(ids: List<Long>, key: String, categoryId: Long): Int = db.withTransaction {
        val now = System.currentTimeMillis()
        var n = 0
        ids.forEach { id ->
            val t = db.transactions().getById(id) ?: return@forEach
            if (t.deletedAt == null && t.kind != TxKind.TRANSFER) { db.transactions().update(t.copy(categoryId = categoryId, updatedAt = now)); n++ }
        }
        if (key.length >= 3) {
            val existing = db.categoryRules().byPattern(key)
            db.categoryRules().upsert(CategoryRuleEntity(id = existing?.id ?: 0, pattern = key, categoryId = categoryId))
        }
        n
    }

    /** Recatégorise les opérations sans catégorie avec les règles et mots-clés actuels. */
    suspend fun recategorizeUncategorized(): Int = db.withTransaction {
        val cat = categorizer()
        val now = System.currentTimeMillis()
        var n = 0
        db.transactions().getAll().filter { it.deletedAt == null && it.categoryId == null && it.kind != TxKind.TRANSFER }.forEach { t ->
            cat.guess(t.label, t.kind == TxKind.EXPENSE)?.let { db.transactions().update(t.copy(categoryId = it, updatedAt = now)); n++ }
        }
        n
    }

    /** Une dépense rangée dans une catégorie de revenu (ou l'inverse) perd sa catégorie, puis est reclassée. */
    suspend fun fixCategoryKinds(): Int = db.withTransaction {
        val kind = db.categories().getAll().associate { it.id to it.kind }
        val now = System.currentTimeMillis()
        var n = 0
        db.transactions().getAll().filter { it.deletedAt == null && it.categoryId != null && it.kind != TxKind.TRANSFER }.forEach { t ->
            val k = kind[t.categoryId] ?: return@forEach
            val ok = (k == app.moneypilot.domain.CategoryKind.EXPENSE) == (t.kind == TxKind.EXPENSE)
            if (!ok) { db.transactions().update(t.copy(categoryId = null, updatedAt = now)); n++ }
        }
        n
    }

    data class Recat(val ids: List<Long>, val fromId: Long?, val toId: Long, val example: String)

    /**
     * Ce que changerait le classement automatique actuel sur tout l'historique. Les choix faits à la main
     * sont des règles apprises, prioritaires : ils restent tels quels.
     */
    suspend fun previewRecategorize(): List<Recat> {
        val cat = categorizer()
        return db.transactions().getAll().filter { it.deletedAt == null && it.kind != TxKind.TRANSFER }
            .mapNotNull { t -> cat.guess(t.label, t.kind == TxKind.EXPENSE)?.takeIf { it != t.categoryId }?.let { Triple(t, t.categoryId, it) } }
            .groupBy { it.second to it.third }
            .map { (k, l) -> Recat(l.map { it.first.id }, k.first, k.second, l.first().first.label) }
            .sortedByDescending { it.ids.size }
    }

    suspend fun applyRecategorize(changes: List<Recat>): Int = db.withTransaction {
        val now = System.currentTimeMillis()
        var n = 0
        changes.forEach { c -> c.ids.forEach { id -> db.transactions().getById(id)?.let { db.transactions().update(it.copy(categoryId = c.toId, updatedAt = now)); n++ } } }
        n
    }

    suspend fun categorizer(): Categorizer {
        val cats = db.categories().getAll().filter { !it.archived }
        return Categorizer(cats.associate { it.name to it.id }, db.categoryRules().getAll().map { it.pattern to it.categoryId },
            db.categories().getAll().filter { it.kind == app.moneypilot.domain.CategoryKind.EXPENSE }.map { it.id }.toSet())
    }

    // ---------- Import (fichiers et banque) ----------

    suspend fun planImport(walletId: Long, lines: List<app.moneypilot.domain.importing.ImportedLine>, source: String? = null) =
        ImportPlanner.plan(lines, db.transactions().getAll().filter { it.walletId == walletId }, source = source)

    data class ImportResult(val inserted: Int, val reconciled: Int, val skipped: Int)

    /**
     * Enregistre les lignes cochées. Les doublons probables NON cochés sont rapprochés :
     * la saisie manuelle existante reçoit l'identifiant bancaire, et ne sera plus proposée.
     */
    suspend fun applyImport(
        walletId: Long,
        plan: List<ImportPlanner.PlannedLine>,
        selected: Set<String>,
        source: String,
    ): ImportResult = db.withTransaction {
        val cat = categorizer()
        val now = System.currentTimeMillis()
        val toInsert = plan.filter { it.status != ImportPlanner.Status.ALREADY_IMPORTED && it.line.externalId in selected }.map { p ->
            val l = p.line
            val expense = l.amountCents < 0
            TransactionEntity(
                walletId = walletId, amountCents = l.amountCents,
                kind = if (expense) TxKind.EXPENSE else TxKind.INCOME,
                categoryId = cat.guess(l.label, expense) ?: if (expense) cat.byMcc(l.mcc) else null, label = l.label.take(140), note = "",
                dateEpochDay = l.date.toEpochDay(), externalId = l.externalId, importSource = source,
                createdAt = now, updatedAt = now,
            )
        }
        val ids = db.transactions().insertIgnore(toInsert)
        var reconciled = 0
        plan.filter { it.status == ImportPlanner.Status.POSSIBLE_DUPLICATE && it.line.externalId !in selected && it.matchedTxId != null }
            .forEach { p ->
                val t = db.transactions().getById(p.matchedTxId!!) ?: return@forEach
                if (t.externalId == null) {
                    db.transactions().update(t.copy(externalId = p.line.externalId, importSource = source, updatedAt = now))
                    reconciled++
                }
            }
        ImportResult(inserted = ids.count { it > 0 }, reconciled = reconciled, skipped = plan.size - ids.count { it > 0 } - reconciled)
    }

    // ---------- Virements internes ----------

    /** Transforme une dépense et un revenu existants en un virement (deux jambes liées). */
    suspend fun convertPairToTransfer(debitId: Long, creditId: Long) = db.withTransaction {
        val d = db.transactions().getById(debitId) ?: return@withTransaction
        val c = db.transactions().getById(creditId) ?: return@withTransaction
        require(d.amountCents < 0 && c.amountCents == -d.amountCents && d.walletId != c.walletId) { "Paire incohérente" }
        val gid = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        db.transactions().update(d.copy(kind = TxKind.TRANSFER, categoryId = null, transferGroupId = gid, updatedAt = now))
        db.transactions().update(c.copy(kind = TxKind.TRANSFER, categoryId = null, transferGroupId = gid, updatedAt = now))
    }

    /**
     * Transforme UNE opération en virement vers/depuis [otherWalletId].
     * Si la contrepartie existe déjà (importée de l'autre compte), elle est réutilisée ;
     * sinon la seconde jambe est créée.
     */
    suspend fun convertToTransfer(txId: Long, otherWalletId: Long): Boolean = db.withTransaction {
        val t = db.transactions().getById(txId) ?: return@withTransaction false
        require(t.kind != TxKind.TRANSFER && t.walletId != otherWalletId)
        val counterpart = db.transactions().activeForWallet(otherWalletId).firstOrNull {
            it.kind != TxKind.TRANSFER && it.amountCents == -t.amountCents && kotlin.math.abs(it.dateEpochDay - t.dateEpochDay) <= 5
        }
        if (counterpart != null) {
            if (t.amountCents < 0) convertPairToTransfer(t.id, counterpart.id) else convertPairToTransfer(counterpart.id, t.id)
            return@withTransaction true
        }
        val gid = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        db.transactions().update(t.copy(kind = TxKind.TRANSFER, categoryId = null, transferGroupId = gid, updatedAt = now))
        db.transactions().insert(
            TransactionEntity(walletId = otherWalletId, amountCents = -t.amountCents, kind = TxKind.TRANSFER, categoryId = null,
                label = t.label, dateEpochDay = t.dateEpochDay, transferGroupId = gid, createdAt = now, updatedAt = now)
        )
        false
    }

    /** Détection automatique après un import bancaire. Retourne le nombre de virements reconnus. */
    /** Corrige les virements internes appariés avec le versement d'une autre personne (voir TransferDetector.swapRepairs). */
    suspend fun repairSwappedTransfers(): Int = db.withTransaction {
        val all = db.transactions().getAll()
        val pairs = app.moneypilot.domain.TransferDetector.swapRepairs(all)
        if (pairs.isEmpty()) return@withTransaction 0
        val cat = categorizer()
        val now = System.currentTimeMillis()
        pairs.forEach { (legId, incomeId) ->
            val leg = all.first { it.id == legId }
            val inc = all.first { it.id == incomeId }
            db.transactions().update(inc.copy(kind = TxKind.TRANSFER, categoryId = null, transferGroupId = leg.transferGroupId, updatedAt = now))
            db.transactions().update(leg.copy(kind = TxKind.INCOME, transferGroupId = null, categoryId = cat.guess(leg.label, false), updatedAt = now))
        }
        pairs.size
    }

    suspend fun autoDetectTransfers(): Int {
        val pairs = app.moneypilot.domain.TransferDetector.detect(db.transactions().getAll())
        pairs.forEach { convertPairToTransfer(it.debitId, it.creditId) }
        return pairs.size
    }

    /** Opérations importées à 0,00 € (validations techniques) : mises à la corbeille. */
    suspend fun trashZeroAmount(): Int {
        val ids = db.transactions().getAll().filter { it.deletedAt == null && it.amountCents == 0L && it.importSource != null }.map { it.id }
        if (ids.isNotEmpty()) db.transactions().softDelete(ids, System.currentTimeMillis())
        return ids.size
    }

    /** Met à la corbeille (réversible) les doublons créés par deux imports d'une même opération. */
    suspend fun trashImportDuplicates(): Int = db.withTransaction {
        val extras = app.moneypilot.domain.DuplicateFinder.extras(db.transactions().getAll())
        if (extras.isNotEmpty()) db.transactions().softDelete(extras.map { it.id }, System.currentTimeMillis())
        extras.size
    }

    /** Transforme les mouvements « vers/depuis compte d'épargne » en virements vers [savingsWalletId]. */
    suspend fun convertSavingsMoves(savingsWalletId: Long): Int {
        val list = app.moneypilot.domain.SavingsMoves.candidates(db.transactions().getAll(), excludeWalletId = savingsWalletId)
        list.forEach { convertToTransfer(it.id, savingsWalletId) }
        return list.size
    }

    /** Transforme les mouvements vers/depuis les placements Revolut en virements vers [investWalletId]. */
    suspend fun convertInvestMoves(investWalletId: Long): Int {
        val list = app.moneypilot.domain.InvestMoves.candidates(db.transactions().getAll(), excludeWalletId = investWalletId)
        list.forEach { convertToTransfer(it.id, investWalletId) }
        return list.size
    }

    /** Crée le portefeuille de placements, y range les mouvements, et règle sa valeur sur [valueCents]. */
    suspend fun setupInvestWallet(name: String, valueCents: Long): Pair<Long, Int> {
        val id = saveWallet(WalletEntity(name = name, type = app.moneypilot.domain.WalletType.PLACEMENT, initialBalanceCents = 0))
        val n = convertInvestMoves(id)
        setWalletValue(id, valueCents)
        return id to n
    }

    /**
     * Épargne, placements, espèces : un solde reconstitué sous zéro est impossible. Le solde de départ est relevé du strict
     * nécessaire (intérêts ou gains que la banque ne transmet pas). [anchors] : jour du dernier solde saisi, par
     * portefeuille ; à défaut, le jour de sa création. Retourne le nombre de comptes corrigés.
     */
    suspend fun fixImpossibleNegatives(anchors: Map<Long, Long>): Int = db.withTransaction {
        val all = db.transactions().getAll()
        val zone = java.time.ZoneId.systemDefault()
        var n = 0
        db.wallets().getAll().filter { !it.archived && it.type in app.moneypilot.domain.NonNegative.TYPES }.forEach { w ->
            val from = anchors[w.id] ?: java.time.Instant.ofEpochMilli(w.createdAt).atZone(zone).toLocalDate().toEpochDay()
            val missing = app.moneypilot.domain.NonNegative.deficit(w, all, from)
            if (missing > 0) { db.wallets().update(w.copy(initialBalanceCents = w.initialBalanceCents + missing)); n++ }
        }
        n
    }

    // ---------- Échange avec Étal (Vinted Assistant) ----------

    suspend fun echangeBanque(depuis: LocalDate, now: String): app.moneypilot.domain.Echange.Banque =
        app.moneypilot.domain.Echange.banque(db.transactions().getAll(), db.categories().getAll(), depuis, now)

    /**
     * Preuves bancaires pour Étal (contrat version 2) : met le journal à jour avec l'état actuel des mouvements des
     * plateformes, puis renvoie les événements postérieurs à [apres] et les totaux de contrôle. Le journal n'est jamais
     * réécrit : seules des lignes s'ajoutent.
     */
    suspend fun echangeMouvements(apres: Long, depuis: LocalDate, now: String): Preuves.Document = db.withTransaction {
        val j = db.etalJournal()
        val current = Preuves.current(db.transactions().getAll(), db.categories().getAll(), depuis)
        val t = System.currentTimeMillis()
        Preuves.plan(current, j.latest().map(::evenement), depuis).forEach { e ->
            j.insert(EtalJournalEntity(
                mouvementId = e.id, type = e.type, remplace = e.remplace, raison = e.raison, createdAt = t,
                json = e.mouvement?.let { Echange.json.encodeToString(Preuves.Mouvement.serializer(), it) },
            ))
        }
        val last = j.lastSeq()
        val page = j.after(apres.coerceAtLeast(0), Preuves.PAGE + 1)
        Preuves.Document(
            genere = now, journal = j.firstCreatedAt()?.toString().orEmpty(), apres = apres, dernierSeq = last,
            reprise = apres > last, suite = page.size > Preuves.PAGE,
            evenements = page.take(Preuves.PAGE).map(::evenement), totaux = Preuves.totaux(j.latest().map(::evenement)),
        )
    }

    private fun evenement(e: EtalJournalEntity) = Preuves.Evenement(
        seq = e.seq, type = e.type, id = e.mouvementId, remplace = e.remplace, raison = e.raison,
        mouvement = e.json?.let { runCatching { Echange.json.decodeFromString(Preuves.Mouvement.serializer(), it) }.getOrNull() },
    )

    /**
     * Paiements qui règlent une commande fournisseur ou une fourniture d'Étal : classés en « Achats pour la revente ».
     * Aucune règle apprise (un magasin comme Action sert aussi au foyer). Retourne le nombre d'opérations reclassées.
     */
    /**
     * [done] : opérations déjà classées une fois par l'échange ; si l'utilisateur les a sorties de la boutique (achat pour
     * les enfants chez le même fournisseur), on n'y revient pas. Retourne les opérations reclassées.
     */
    suspend fun applyEtalPurchases(a: app.moneypilot.domain.Echange.Activite, done: Set<Long> = emptySet()): List<Long> = db.withTransaction {
        ensureDefaultCategories()
        val cat = db.categories().getAll().firstOrNull {
            Text.fold(it.name) == Text.fold(app.moneypilot.domain.Echange.RESALE_CATEGORY) && it.kind == app.moneypilot.domain.CategoryKind.EXPENSE
        } ?: return@withTransaction emptyList()
        val all = db.transactions().getAll()
        val ids = app.moneypilot.domain.Echange.purchaseMatches(all, a)
        val now = System.currentTimeMillis()
        val change = all.filter { it.id in ids && it.id !in done && it.categoryId != cat.id }
        change.forEach { db.transactions().update(it.copy(categoryId = cat.id, updatedAt = now)) }
        // Déjà dans la bonne catégorie : à mémoriser aussi, pour ne pas les y remettre si on les en sort.
        all.filter { it.id in ids }.map { it.id }
    }

    /** Sortir un paiement de la boutique : plus de catégorie, à reclasser par l'utilisateur. */
    suspend fun leaveBoutique(id: Long) = db.withTransaction {
        db.transactions().getById(id)?.let { db.transactions().update(it.copy(categoryId = null, updatedAt = System.currentTimeMillis())) }
    }

    /** Valeur constatée d'un portefeuille (placements) : le solde de départ est ajusté pour l'atteindre, sans créer d'opération. */
    suspend fun setWalletValue(walletId: Long, valueCents: Long) {
        val legs = db.transactions().activeForWallet(walletId).sumOf { it.amountCents }
        db.wallets().getAll().firstOrNull { it.id == walletId }?.let { db.wallets().update(it.copy(initialBalanceCents = valueCents - legs)) }
    }

    /**
     * Crée le portefeuille d'épargne, y convertit les mouvements, puis règle son solde de départ
     * pour que le solde affiché corresponde à [currentBalanceCents] (solde réel indiqué par l'utilisateur).
     */
    suspend fun setupSavingsWallet(name: String, currentBalanceCents: Long): Pair<Long, Int> {
        val id = saveWallet(WalletEntity(name = name, type = app.moneypilot.domain.WalletType.EPARGNE, initialBalanceCents = 0))
        val n = convertSavingsMoves(id)
        val legs = db.transactions().activeForWallet(id).sumOf { it.amountCents }
        db.wallets().getAll().firstOrNull { it.id == id }?.let { db.wallets().update(it.copy(initialBalanceCents = currentBalanceCents - legs)) }
        return id to n
    }

    /**
     * Fusionne le portefeuille [removeId] dans [keepId] : opérations déplacées (doublons écartés),
     * échéances, objectifs et liaisons bancaires réaffectés, puis suppression du portefeuille vidé.
     * Un virement dont les deux jambes se retrouveraient sur le même portefeuille est supprimé.
     */
    suspend fun mergeWallets(keepId: Long, removeId: Long): app.moneypilot.domain.WalletMerge.Plan = db.withTransaction {
        require(keepId != removeId)
        val all = db.transactions().getAll()
        val plan = app.moneypilot.domain.WalletMerge.plan(keepId, removeId, all)
        // Jambes de virement : une jambe écartée entraîne sa jumelle.
        val dropGroups = all.filter { it.id in plan.dropIds && it.transferGroupId != null }.mapNotNull { it.transferGroupId }.toSet()
        val dropIds = plan.dropIds.toSet() + all.filter { it.transferGroupId in dropGroups }.map { it.id }
        if (dropIds.isNotEmpty()) db.transactions().hardDelete(dropIds.toList())
        val move = plan.moveIds.filter { it !in dropIds }
        if (move.isNotEmpty()) db.transactions().moveToWallet(move, keepId)
        // Virement devenu interne au même portefeuille : il n'a plus de sens.
        db.transactions().getAll().filter { it.transferGroupId != null }.groupBy { it.transferGroupId }.values
            .filter { legs -> legs.size == 2 && legs[0].walletId == legs[1].walletId }
            .forEach { legs -> db.transactions().hardDelete(legs.map { it.id }) }
        db.rules().getAll().filter { it.walletId == removeId }.forEach { db.rules().update(it.copy(walletId = keepId)) }
        db.goals().getAll().filter { it.walletId == removeId }.forEach { db.goals().upsert(it.copy(walletId = keepId)) }
        db.bankLinks().getAll().filter { it.walletId == removeId }.forEach { l ->
            // Une seule liaison par compte : on garde la plus récente.
            val dup = db.bankLinks().getAll().firstOrNull { it.walletId == keepId && it.ibanMasked == l.ibanMasked }
            if (dup != null && dup.validUntilMillis >= l.validUntilMillis) db.bankLinks().delete(l.id)
            else { dup?.let { db.bankLinks().delete(it.id) }; db.bankLinks().upsert(l.copy(walletId = keepId)) }
        }
        if (db.transactions().countForWallet(removeId) == 0) db.wallets().delete(removeId)
        else db.wallets().getAll().firstOrNull { it.id == removeId }?.let { db.wallets().update(it.copy(archived = true)) }
        plan
    }

    /** Aligne le solde affiché d'un portefeuille relié sur le solde comptable annoncé par la banque. */
    suspend fun alignWalletOnBank(walletId: Long, bankBalanceCents: Long) {
        val w = db.wallets().getAll().firstOrNull { it.id == walletId } ?: return
        val sum = db.transactions().activeForWallet(walletId).sumOf { it.amountCents }
        val initial = bankBalanceCents - sum
        if (initial != w.initialBalanceCents) db.wallets().update(w.copy(initialBalanceCents = initial))
    }

    /** Crée les budgets proposés par le coach (sans toucher aux budgets existants). */
    suspend fun applyBudgetSuggestions(suggestions: Map<Long, Long>): Int {
        var n = 0
        suggestions.forEach { (cat, cents) -> if (db.budgets().getForCategory(cat) == null) { setBudget(cat, cents); n++ } }
        return n
    }

    /**
     * Applique les codes d'activité (MCC) transmis par la banque aux opérations DÉJÀ importées et sans catégorie.
     * Rapprochement par référence bancaire, sinon par (date, montant) quand il est unique.
     * Retourne (lignes portant un code, opérations reclassées).
     */
    suspend fun applyMccCodes(walletId: Long, lines: List<app.moneypilot.domain.importing.ImportedLine>): Pair<Int, Int> = db.withTransaction {
        val coded = lines.filter { !it.mcc.isNullOrBlank() }
        if (coded.isEmpty()) return@withTransaction 0 to 0
        val cat = categorizer()
        val byRef = coded.associateBy { it.externalId }
        val byDayAmount = coded.groupBy { it.date.toEpochDay() to it.amountCents }.filterValues { it.size == 1 }.mapValues { it.value.first() }
        val now = System.currentTimeMillis()
        var n = 0
        db.transactions().activeForWallet(walletId).filter { it.categoryId == null && it.kind == TxKind.EXPENSE }.forEach { t ->
            val line = t.externalId?.let { byRef[it] } ?: byDayAmount[t.dateEpochDay to t.amountCents] ?: return@forEach
            cat.byMcc(line.mcc)?.let { db.transactions().update(t.copy(categoryId = it, updatedAt = now)); n++ }
        }
        coded.size to n
    }

    /**
     * Défait un virement reconnu à tort : les opérations importées redeviennent dépense / revenu
     * (et ne seront plus jamais ré-appariées), la jambe créée par l'app est supprimée.
     */
    suspend fun markCardRefunds(walletId: Long, lines: List<app.moneypilot.domain.importing.ImportedLine>): Int = db.withTransaction {
        // 6000 à 6999 : codes financiers (rechargement par carte), qui sont bien des apports.
        val refs = lines.filter { it.amountCents > 0 && it.mcc?.trim()?.toIntOrNull()?.let { c -> c !in 6000..6999 && c > 0 } == true }
            .mapTo(HashSet()) { it.externalId }
        if (refs.isEmpty()) return@withTransaction 0
        val now = System.currentTimeMillis()
        var n = 0
        db.transactions().activeForWallet(walletId).filter { it.amountCents > 0 && it.note.isBlank() && it.externalId in refs }.forEach {
            db.transactions().update(it.copy(note = app.moneypilot.domain.JointShare.REMBOURSEMENT_CARTE, updatedAt = now)); n++
        }
        n
    }

    suspend fun splitTransfer(groupId: String) = db.withTransaction {
        val cat = categorizer()
        val now = System.currentTimeMillis()
        db.transactions().getByTransferGroup(groupId).forEach { t ->
            if (t.importSource == null) db.transactions().hardDelete(listOf(t.id))
            else {
                val expense = t.amountCents < 0
                db.transactions().update(t.copy(
                    kind = if (expense) TxKind.EXPENSE else TxKind.INCOME, transferGroupId = null,
                    categoryId = cat.guess(t.label, expense),
                    note = (t.note + " " + app.moneypilot.domain.TransferDetector.NO_TRANSFER_MARK).trim(), updatedAt = now,
                ))
            }
        }
    }

    /**
     * Rattache les opérations importées à leur échéance (même marchand, montant à ±20 %, une par mois) :
     * l'échéance passe « réglée » toute seule et le prévisionnel ne la compte pas deux fois.
     */
    suspend fun linkRulesToTransactions(): Int = db.withTransaction {
        val rules = db.rules().getAll().filter { it.active }
        if (rules.isEmpty()) return@withTransaction 0
        val from = LocalDate.now().minusMonths(2).withDayOfMonth(1).toEpochDay()
        val all = db.transactions().getAll().filter { it.deletedAt == null }
        var n = 0
        rules.forEach { r ->
            val key = Text.merchantKey(r.label)
            if (key.length < 3) return@forEach
            val linked = all.filter { it.recurringRuleId == r.id }.map { java.time.YearMonth.from(LocalDate.ofEpochDay(it.dateEpochDay)) }.toMutableSet()
            all.filter {
                it.recurringRuleId == null && it.kind == r.kind && it.dateEpochDay >= from && Text.sameMerchant(r.label, it.label) &&
                    kotlin.math.abs(kotlin.math.abs(it.amountCents) - r.amountCents) <= r.amountCents * 20 / 100
            }.sortedBy { it.dateEpochDay }.forEach { t ->
                val m = java.time.YearMonth.from(LocalDate.ofEpochDay(t.dateEpochDay))
                if (linked.add(m)) { db.transactions().update(t.copy(recurringRuleId = r.id)); n++ }
            }
        }
        n
    }

    class Snapshot(
        val wallets: List<WalletEntity>, val categories: List<CategoryEntity>, val transactions: List<TransactionEntity>,
        val budgets: List<BudgetEntity>, val rules: List<RecurringRuleEntity>, val links: List<BankLinkEntity>,
        val planned: List<PlannedExpenseEntity> = emptyList(), val coffre: List<CoffrePaymentEntity> = emptyList(),
    )

    /** Lecture ponctuelle de tout l'état (pour les contrôles en arrière-plan). */
    suspend fun snapshot() = Snapshot(db.wallets().getAll(), db.categories().getAll(), db.transactions().getAll().filter { it.deletedAt == null },
        db.budgets().getAll(), db.rules().getAll(), db.bankLinks().getAll(), db.planned().getAll(), db.coffrePayments().getAll())

    // ---------- Dépenses à prévoir ----------

    val planned = db.planned().observeAll()

    suspend fun savePlanned(e: PlannedExpenseEntity) {
        require(e.name.isNotBlank() && e.amountCents > 0 && e.paidCents >= 0)
        db.planned().upsert(e)
    }
    suspend fun deletePlanned(id: Long) = db.planned().delete(id)

    // ---------- Paiements à faire de Coffre ----------

    val coffrePayments = db.coffrePayments().observeAll()

    /** Remplace toute la liste : un paiement qui n'y est plus est fait ou supprimé dans Coffre. Aucune opération n'est créée. */
    suspend fun replaceCoffrePayments(list: List<CoffrePaymentEntity>) = db.withTransaction {
        if (db.coffrePayments().getAll() != list.sortedWith(compareBy({ it.dateEpochDay }, { it.cle }))) {
            db.coffrePayments().deleteAll()
            db.coffrePayments().insertAll(list)
        }
    }

    // ---------- Objectifs ----------

    suspend fun saveGoal(g: GoalEntity) = db.goals().upsert(g)
    suspend fun deleteGoal(id: Long) = db.goals().delete(id)

    // ---------- Comptes bancaires reliés ----------

    suspend fun saveBankLink(l: BankLinkEntity) {
        val existing = db.bankLinks().byUid(l.accountUid)
        db.bankLinks().upsert(l.copy(id = existing?.id ?: l.id))
        // (Une liaison créée après autorisation a lastSyncMillis = null : la synchro suivante
        // redemande tout l'historique ; les doublons sont écartés par l'identifiant bancaire.)
    }
    suspend fun deleteBankLink(id: Long) = db.bankLinks().delete(id)
    suspend fun bankLinksNow() = db.bankLinks().getAll()

    /**
     * Virement interne en partie double : deux lignes liées, écrites dans UNE transaction SQL.
     * Si [groupId] est fourni, l'ancien virement est remplacé.
     */
    suspend fun saveTransfer(
        groupId: String?,
        fromWalletId: Long,
        toWalletId: Long,
        amountCents: Long,
        label: String,
        date: LocalDate,
    ) {
        require(amountCents > 0) { "Montant strictement positif attendu" }
        require(fromWalletId != toWalletId) { "Portefeuilles source et destination identiques" }
        val now = System.currentTimeMillis()
        val text = label.trim().ifEmpty { "Virement interne" }
        db.withTransaction {
            val gid = groupId ?: UUID.randomUUID().toString()
            val existing = if (groupId != null) db.transactions().getByTransferGroup(groupId) else emptyList()
            val debit = existing.firstOrNull { it.amountCents < 0 }
            val credit = existing.firstOrNull { it.amountCents > 0 }
            val newDebit = TransactionEntity(
                id = debit?.id ?: 0, walletId = fromWalletId, amountCents = -amountCents, kind = TxKind.TRANSFER,
                categoryId = null, label = text, dateEpochDay = date.toEpochDay(), transferGroupId = gid,
                createdAt = debit?.createdAt ?: now, updatedAt = now,
            )
            val newCredit = newDebit.copy(id = credit?.id ?: 0, walletId = toWalletId, amountCents = amountCents,
                createdAt = credit?.createdAt ?: now)
            if (debit == null) db.transactions().insert(newDebit) else db.transactions().update(newDebit)
            if (credit == null) db.transactions().insert(newCredit) else db.transactions().update(newCredit)
        }
    }

    suspend fun getTransaction(id: Long) = db.transactions().getById(id)
    suspend fun getTransferLegs(groupId: String) = db.transactions().getByTransferGroup(groupId)

    /** Corbeille. Un virement part toujours avec ses deux jambes. */
    suspend fun moveToTrash(tx: TransactionEntity) = db.withTransaction {
        db.transactions().softDelete(idsOfGroup(tx), System.currentTimeMillis())
    }

    /** Plusieurs opérations à la corbeille d'un coup (un virement part avec ses deux jambes). */
    suspend fun trashMany(ids: List<Long>) = db.withTransaction {
        val all = ids.mapNotNull { db.transactions().getById(it) }.flatMap { idsOfGroup(it) }.distinct()
        db.transactions().softDelete(all, System.currentTimeMillis())
        all.size
    }

    /**
     * Même catégorie pour plusieurs opérations. Seules celles du bon sens (dépense ou revenu) changent ;
     * chaque marchand concerné apprend la règle. Renvoie le nombre d'opérations modifiées.
     */
    suspend fun setCategoryMany(ids: List<Long>, categoryId: Long): Int = db.withTransaction {
        val cat = db.categories().getAll().firstOrNull { it.id == categoryId } ?: return@withTransaction 0
        val wantExpense = cat.kind == app.moneypilot.domain.CategoryKind.EXPENSE
        val now = System.currentTimeMillis()
        val changed = ids.mapNotNull { db.transactions().getById(it) }
            .filter { it.kind != TxKind.TRANSFER && (it.kind == TxKind.EXPENSE) == wantExpense && it.categoryId != categoryId }
        changed.forEach { db.transactions().update(it.copy(categoryId = categoryId, updatedAt = now)) }
        changed.map { it.label }.distinctBy { Text.merchantKey(it) }.forEach { learnCategory(it, categoryId) }
        changed.size
    }

    /**
     * Remboursement lié : la rentrée vient en déduction de la dépense d'origine (même catégorie), au lieu de gonfler
     * les revenus. Elle devient une « dépense » positive : les totaux de la catégorie sont nets.
     */
    suspend fun markAsRefund(refundId: Long, expenseId: Long) = markAsRefund(refundId, listOf(expenseId))

    /** Un remboursement peut couvrir plusieurs dépenses du même jour (deux péages remboursés ensemble). */
    suspend fun markAsRefund(refundId: Long, expenseIds: List<Long>) = db.withTransaction {
        val r = db.transactions().getById(refundId) ?: return@withTransaction
        val es = expenseIds.mapNotNull { db.transactions().getById(it) }
        if (es.isEmpty()) return@withTransaction
        require(r.amountCents > 0 && es.all { it.amountCents < 0 })
        val d = LocalDate.ofEpochDay(es.first().dateEpochDay)
        val what = es.joinToString(", ") { "« ${Text.prettyLabel(it.label).take(30)} »" }
        val note = listOf(r.note, "Remboursement de $what du ${d.dayOfMonth}/${d.monthValue}").filter { it.isNotBlank() }.joinToString(" · ")
        db.transactions().update(r.copy(kind = TxKind.EXPENSE, categoryId = es.first().categoryId, note = note, updatedAt = System.currentTimeMillis()))
    }

    suspend fun restoreFromTrash(tx: TransactionEntity) = db.withTransaction {
        db.transactions().restore(idsOfGroup(tx), System.currentTimeMillis())
    }

    suspend fun purgeFromTrash(tx: TransactionEntity) = db.withTransaction {
        db.transactions().purge(idsOfGroup(tx))
    }

    suspend fun emptyTrash() = db.transactions().purgeAllDeleted()

    private suspend fun idsOfGroup(tx: TransactionEntity): List<Long> =
        tx.transferGroupId?.let { g -> db.transactions().getByTransferGroup(g).map { it.id } } ?: listOf(tx.id)

    // ---------- Portefeuilles ----------

    /** Retourne l'identifiant du portefeuille (nouveau ou existant). */
    suspend fun saveWallet(w: WalletEntity): Long =
        if (w.id == 0L) db.wallets().insert(w) else { db.wallets().update(w); w.id }

    suspend fun walletHasTransactions(id: Long) = db.transactions().countForWallet(id) > 0

    // ---------- Catégories ----------

    suspend fun saveCategory(c: CategoryEntity) {
        if (c.id == 0L) db.categories().insert(c) else db.categories().update(c)
    }

    // ---------- Budgets ----------

    suspend fun setBudget(categoryId: Long, limitCents: Long?) = db.withTransaction {
        if (limitCents == null || limitCents <= 0) {
            db.budgets().deleteForCategory(categoryId)
        } else {
            val existing = db.budgets().getForCategory(categoryId)
            db.budgets().upsert(BudgetEntity(id = existing?.id ?: 0, categoryId = categoryId, monthlyLimitCents = limitCents))
        }
    }

    // ---------- Échéances ----------

    suspend fun saveRule(r: RecurringRuleEntity) {
        require(r.kind != TxKind.TRANSFER)
        require(r.amountCents > 0)
        if (r.id == 0L) db.rules().insert(r) else db.rules().update(r)
    }

    /**
     * Versements de l'employeur arrivés sans catégorie (libellé différent : « Novembre 2026 », « Avance ») :
     * classés en Salaire dès 100 €, en dessous ce sont des frais remboursés (carburant, péage), laissés tels quels.
     */
    suspend fun classifyEmployerPayments(): Int {
        val cats = db.categories().getAll()
        val salary = cats.firstOrNull { Text.fold(it.name) == "SALAIRE" } ?: return 0
        val txs = db.transactions().getAll()
        val keys = app.moneypilot.domain.Salary.employerKeys(txs, cats)
        if (keys.isEmpty()) return 0
        val now = System.currentTimeMillis()
        val todo = txs.filter { it.deletedAt == null && it.kind == TxKind.INCOME && it.categoryId == null &&
            it.amountCents >= app.moneypilot.domain.Salary.MIN_CENTS && Text.merchantKey(it.label) in keys }
        todo.forEach { db.transactions().update(it.copy(categoryId = salary.id, updatedAt = now)) }
        return todo.size
    }

    /** Libellés d'échéances illisibles (référence de facture, codes) remplacés par une version courte qui désigne le même marchand. */
    suspend fun prettifyRuleLabels(): Int {
        var n = 0
        db.rules().getAll().forEach { r ->
            val p = Text.prettyLabel(r.label)
            if (p != r.label && p.length >= 3 && Text.sameMerchant(p, r.label)) { db.rules().update(r.copy(label = p)); n++ }
        }
        return n
    }

    /** Les opérations déjà passées sont conservées, simplement détachées de la règle. */
    suspend fun deleteRule(id: Long) = db.withTransaction {
        db.transactions().detachRule(id)
        db.rules().delete(id)
    }

    /** Confirme le paiement d'une échéance : crée une vraie opération liée à la règle. */
    suspend fun markRulePaid(rule: RecurringRuleEntity, amountCents: Long, date: LocalDate, walletId: Long) =
        saveIncomeOrExpense(
            id = null, kind = rule.kind, walletId = walletId, amountCents = amountCents,
            categoryId = rule.categoryId, label = rule.label, note = "Échéance", date = date,
            recurringRuleId = rule.id,
        )

    // ---------- Sauvegarde ----------

    suspend fun exportBackup(password: CharArray, appVersion: String, settings: Map<String, String> = emptyMap()): ByteArray = withContext(Dispatchers.Default) {
        val content = db.withTransaction {
            BackupContent(
                db.wallets().getAll(), db.categories().getAll(), db.transactions().getAll(),
                db.budgets().getAll(), db.rules().getAll(),
                db.goals().getAll(), db.categoryRules().getAll(), db.planned().getAll(),
            )
        }
        val json = BackupFile.json.encodeToString(BackupFile.serializer(),
            BackupMapper.toFile(content.copy(settings = settings), appVersion, System.currentTimeMillis()))
        BackupCrypto.encrypt(json.toByteArray(Charsets.UTF_8), password)
    }

    /** Déchiffre et valide, sans rien écrire. Sert à afficher un aperçu avant confirmation. */
    suspend fun readBackup(data: ByteArray, password: CharArray): BackupContent = withContext(Dispatchers.Default) {
        val plain = BackupCrypto.decrypt(data, password)
        val file = try {
            BackupFile.json.decodeFromString(BackupFile.serializer(), plain.toString(Charsets.UTF_8))
        } catch (e: Exception) {
            throw BackupCrypto.InvalidBackupException("Contenu de sauvegarde illisible.")
        }
        BackupMapper.toContent(file)
    }

    /** Remplace TOUTES les données par celles de la sauvegarde, de façon atomique. */
    suspend fun replaceAll(c: BackupContent) = db.withTransaction {
        // Les liaisons bancaires ne sont pas sauvegardées : elles pointeraient vers d'autres portefeuilles.
        db.bankLinks().deleteAll()
        db.liveOps().deleteAll()
        db.planned().deleteAll()
        db.goals().deleteAll()
        db.categoryRules().deleteAll()
        db.transactions().deleteAll()
        db.budgets().deleteAll()
        db.rules().deleteAll()
        db.categories().deleteAll()
        db.wallets().deleteAll()
        db.wallets().insertAll(c.wallets)
        db.categories().insertAll(c.categories)
        db.rules().insertAll(c.rules)
        db.budgets().insertAll(c.budgets)
        db.transactions().insertAll(c.transactions)
        db.goals().insertAll(c.goals)
        db.categoryRules().insertAll(c.categoryRules)
        db.planned().insertAll(c.planned)
    }
}
