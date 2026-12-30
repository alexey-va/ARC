package ru.arc.blokbank

import com.google.gson.JsonDeserializer
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import ru.arc.board.money.BoardTransfer
import ru.arc.board.receiptFields
import ru.arc.redis.safety.BoundedJsonCodec
import ru.arc.redis.safety.JsonArrayContract
import ru.arc.redis.safety.JsonObjectContract
import ru.arc.redis.safety.JsonResourceBounds
import ru.arc.redis.safety.JsonRootContract
import ru.arc.util.Common

internal const val BANK_KEY = "arc.blokbank.accounts.v1"
private val required = setOf("id", "revision", "checks", "reputation", "earnedMinor", "history")
private val common = required + setOf("pending", "lastReceipt")
private val receipts = mapOf("pending" to receiptFields, "lastReceipt" to receiptFields)
private val termFields = JsonObjectContract(setOf("plan", "coins", "openedAt", "rates"))
private val legacyFields = JsonObjectContract(
    allowedFields = common + setOf("checkUntil", "lastEventAt", "deposit", "event"),
    requiredFields = required + setOf("checkUntil", "lastEventAt"),
    fieldContracts = receipts + ("deposit" to termFields),
)
private val portfolioFields = JsonObjectContract(
    allowedFields = common + setOf("positions", "opening", "withdrawing", "loan", "call", "nextCallAt"),
    requiredFields = required + "positions",
    fieldContracts = receipts + mapOf(
        "opening" to termFields,
        "loan" to JsonObjectContract(setOf("receipt"), fieldContracts = mapOf("receipt" to receiptFields)),
        "call" to JsonObjectContract(setOf("startedAt", "scene", "step")),
        "positions" to JsonArrayContract(maxEntries = BANK_SLOTS, elementContract = JsonObjectContract(
            setOf("term", "receipt", "checkUntil", "reinvestedMinor"),
            requiredFields = setOf("term", "receipt", "checkUntil"),
            fieldContracts = mapOf("term" to termFields, "receipt" to receiptFields),
        )),
    ),
)

/** Decode the old singleton in memory. Only a successful normal CAS writes the new form. */
private fun readLegacy(json: JsonObject): BankAccount {
    val account = Common.gson.fromJson(json, BankAccount::class.java).copy(positions = emptyList())
    val checkUntil = json["checkUntil"].asLong
    require(checkUntil >= 0 && json["lastEventAt"].asLong >= 0)
    val term = json["deposit"]?.let { Common.gson.fromJson(it, BankDeposit::class.java) }
    if (term == null) {
        require(checkUntil == 0L && account.pending == null)
        return account
    }
    require(term.plan !in BankPlan.offers)
    if (account.pending?.kind == BoardTransfer.BANK_DEPOSIT) {
        require(checkUntil == 0L)
        return account.copy(opening = term)
    }
    val position = BankPosition(term, requireNotNull(account.lastReceipt), checkUntil)
    return account.copy(positions = listOf(position), withdrawing = if (account.pending == null) null else position.id)
}

private val readAccount = JsonDeserializer<BankAccount> { value, _, _ ->
    if (value.asJsonObject.has("positions")) Common.gson.fromJson(value, BankAccount::class.java)
    else readLegacy(value.asJsonObject)
}

internal val bankCodec = BoundedJsonCodec(
    Common.gson.newBuilder().registerTypeAdapter(BankAccount::class.java, readAccount).create(),
    BankAccount::class.java,
    object : JsonRootContract {
        override fun validate(value: JsonElement) {
            if (value.asJsonObject.has("positions")) portfolioFields.validate(value) else legacyFields.validate(value)
        }
    },
    JsonResourceBounds(maxCharacters = 8192, maxDepth = 6, maxContainerEntries = 24, maxTotalNodes = 256, maxStringCharacters = 128),
    BankAccount::validate,
)
