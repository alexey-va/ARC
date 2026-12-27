package ru.arc.treasure.core

import org.bukkit.Bukkit
import org.bukkit.NamespacedKey
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import ru.arc.enchanting.presentFreshAdvancedItem
import java.lang.invoke.MethodHandles
import java.lang.invoke.MethodType
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.logging.Level

private val VERIFIED_AE_PLUGIN_VERSIONS = setOf("9.24.13", "9.24.15", "9.25.1")
private val PUBLIC_MAGIC_DUST_GROUPS = setOf("SIMPLE", "UNIQUE", "ELITE", "ULTIMATE", "LEGENDARY")

/**
 * Materializes the small allowlist of AE rewards as AE-owned ItemStacks.
 *
 * Bind the legacy static factories or the loaded 9.25.1 item registry once
 * against the owning plugin classloader. Read back the exact native markers.
 * It never dispatches a command or manufactures AE metadata itself.
 */
object AeNativeItems {
    private const val PLUGIN_NAME = "AdvancedEnchantments"

    private val materializer = AeNativeItemMaterializer(::nativeFactories)

    fun supports(treasure: Treasure.Ae): Boolean = materializer.supports(treasure)

    fun available(): Boolean = materializer.available()

    fun create(
        treasure: Treasure.Ae,
        preview: Boolean = false,
    ): List<ItemStack>? = materializer.create(treasure, preview)

    /** Creates the configured one-item wild-loot dust from AE's bound native factory. */
    internal fun createMagicDust(group: String, successPercent: Int): ItemStack? {
        val canonicalGroup = group.trim().uppercase(Locale.ROOT)
        if (canonicalGroup !in PUBLIC_MAGIC_DUST_GROUPS || successPercent !in 1..15) return null
        return materializer.createMagicDust(canonicalGroup, successPercent)
    }

    internal fun supportsPluginVersion(version: String): Boolean = version in VERIFIED_AE_PLUGIN_VERSIONS

    @Volatile
    private var cachedBinding: CachedBinding? = null

    private val bindingLock = Any()

    private fun nativeFactories(): AeNativeItemFactories? {
        val provider = Bukkit.getPluginManager().getPlugin(PLUGIN_NAME) ?: return null
        if (!provider.isEnabled || !supportsPluginVersion(provider.description.version)) {
            return null
        }

        cachedBinding?.takeIf { it.provider === provider }?.let { return it.factories }
        return synchronized(bindingLock) {
            cachedBinding?.takeIf { it.provider === provider }?.let { return@synchronized it.factories }
            val factories = ReflectiveAeNativeItemFactories.bind(provider)
            cachedBinding = CachedBinding(provider, factories)
            factories
        }
    }

    private data class CachedBinding(
        val provider: Plugin,
        val factories: AeNativeItemFactories?,
    )

}

internal interface AeNativeItemFactories {
    fun magicDust(group: String, successPercent: Int): ItemStack?

    fun whiteScroll(): ItemStack?

    fun blackScroll(successPercent: Int): ItemStack?

    fun randomizer(group: String): ItemStack?

    fun holyWhiteScroll(): ItemStack?
}

/** Small pure materialization boundary so reward shape/quantity can be tested without an AE server. */
internal class AeNativeItemMaterializer(
    private val factoryProvider: () -> AeNativeItemFactories?,
) {
    fun supports(treasure: Treasure.Ae): Boolean = request(treasure) != null

    fun available(): Boolean = factoryProvider() != null

    fun createMagicDust(group: String, successPercent: Int): ItemStack? {
        if (group !in PUBLIC_MAGIC_DUST_GROUPS || successPercent !in 1..15) return null
        val prototype = factoryProvider()?.magicDust(group, successPercent) ?: return null
        if (prototype.type.isAir || prototype.amount != 1) return null
        return prototype.clone()
    }

    fun create(
        treasure: Treasure.Ae,
        preview: Boolean = false,
    ): List<ItemStack>? {
        val request = request(treasure) ?: return null
        val factories = factoryProvider() ?: return null
        val prototype =
            when (request.kind) {
                NativeAeKind.MAGIC_DUST ->
                    factories.magicDust(
                        group(request.groupArg, preview) ?: return null,
                        value(request.valueArg, preview) ?: return null,
                    )

                NativeAeKind.WHITE_SCROLL -> factories.whiteScroll()
                NativeAeKind.BLACK_SCROLL -> factories.blackScroll(value(request.valueArg, preview) ?: return null)
                NativeAeKind.RANDOMIZATION_SCROLL -> factories.randomizer(group(request.groupArg, preview) ?: return null)
                NativeAeKind.HOLY_WHITE_SCROLL -> factories.holyWhiteScroll()
            } ?: return null

        return split(prototype, request.amount)
    }

    private fun request(treasure: Treasure.Ae): NativeAeRequest? {
        if (treasure.kind != AeKind.ITEM || treasure.amount !in 1..64) return null

        return when (treasure.itemName?.lowercase(Locale.ROOT)) {
            "magic" -> {
                if (treasure.args.size != 2 || treasure.args[0] != AeArg.RandomTier) return null
                val percent = percentage(treasure.args[1]) ?: return null
                NativeAeRequest(NativeAeKind.MAGIC_DUST, treasure.amount, AeArg.RandomTier, percent)
            }

            "whitescroll" ->
                if (treasure.args.isEmpty()) NativeAeRequest(NativeAeKind.WHITE_SCROLL, treasure.amount) else null

            "blackscroll" -> {
                if (treasure.args.size != 1) return null
                val percent = percentage(treasure.args.single()) ?: return null
                NativeAeRequest(NativeAeKind.BLACK_SCROLL, treasure.amount, valueArg = percent)
            }

            "randomizer" ->
                if (treasure.args == listOf(AeArg.RandomTier)) {
                    NativeAeRequest(NativeAeKind.RANDOMIZATION_SCROLL, treasure.amount, groupArg = AeArg.RandomTier)
                } else {
                    null
                }

            "holywhitescroll" ->
                if (treasure.args.isEmpty()) NativeAeRequest(NativeAeKind.HOLY_WHITE_SCROLL, treasure.amount) else null

            else -> null
        }
    }

    private fun percentage(arg: AeArg): AeArg.IntRange? =
        (arg as? AeArg.IntRange)?.takeIf { it.min in 1..100 && it.max in it.min..100 }

    private fun group(
        arg: AeArg?,
        preview: Boolean,
    ): String? =
        when {
            arg == null -> null
            preview -> "SIMPLE"
            else -> AeLoot.resolveArg(arg)
        }

    private fun value(
        arg: AeArg.IntRange?,
        preview: Boolean,
    ): Int? {
        arg ?: return null
        if (preview) return arg.min + (arg.max - arg.min) / 2
        return AeLoot.rollInt(arg.min, arg.max)
    }

    private fun split(
        prototype: ItemStack,
        amount: Int,
    ): List<ItemStack>? {
        val maxStackSize = prototype.maxStackSize
        if (maxStackSize <= 0) return null

        val stacks = mutableListOf<ItemStack>()
        var remaining = amount
        while (remaining > 0) {
            val stack = prototype.clone()
            val stackAmount = minOf(remaining, maxStackSize)
            stack.amount = stackAmount
            stacks += stack
            remaining -= stackAmount
        }
        return stacks
    }
}

private data class NativeAeRequest(
    val kind: NativeAeKind,
    val amount: Int,
    val groupArg: AeArg? = null,
    val valueArg: AeArg.IntRange? = null,
)

internal enum class NativeAeKind(marker: String) {
    MAGIC_DUST("magic"),
    WHITE_SCROLL("whitescroll-item"),
    BLACK_SCROLL("blackscroll"),
    RANDOMIZATION_SCROLL("randomizationscroll"),
    HOLY_WHITE_SCROLL("holywhitescroll"),
    ;

    private val key = NamespacedKey("advancedenchantments", marker)

    fun matches(item: ItemStack, group: String?, success: Int?): Boolean {
        if (item.type.isAir || item.amount != 1) return false
        val tags = item.persistentDataContainer
        if (entries.any { it != this && tags.has(it.key) }) return false
        fun value(key: NamespacedKey) = if (tags.has(key, PersistentDataType.STRING)) tags.get(key, PersistentDataType.STRING) else null
        if (this == MAGIC_DUST) {
            if (success == null || value(key) != success.toString()) return false
        } else if (value(key) != "true") return false
        if (this == BLACK_SCROLL && (success == null || value(successKey) != success.toString())) return false
        if (this == MAGIC_DUST || this == RANDOMIZATION_SCROLL) return group != null && value(groupKey) == group
        return true
    }

    private companion object {
        val groupKey = NamespacedKey("advancedenchantments", "grouptype")
        val successKey = NamespacedKey("advancedenchantments", "success")
    }
}

private typealias AeItemFactory = (NativeAeKind, Any?, Int?) -> ItemStack?

private class ReflectiveAeNativeItemFactories(
    private val matchGroup: Method,
    private val groupName: Method,
    private val create: AeItemFactory,
) : AeNativeItemFactories {
    private val failureLogged = AtomicBoolean(false)

    override fun magicDust(group: String, successPercent: Int) = item(NativeAeKind.MAGIC_DUST, group, successPercent)

    override fun whiteScroll() = item(NativeAeKind.WHITE_SCROLL)

    override fun blackScroll(successPercent: Int) = item(NativeAeKind.BLACK_SCROLL, success = successPercent)

    override fun randomizer(group: String) = item(NativeAeKind.RANDOMIZATION_SCROLL, group)

    override fun holyWhiteScroll() = item(NativeAeKind.HOLY_WHITE_SCROLL)

    private fun item(kind: NativeAeKind, group: String? = null, success: Int? = null): ItemStack? {
        return try {
            // AE matchGroup substitutes the first loaded group for an unknown name.
            val nativeGroup = group?.let { name ->
                matchGroup.invoke(null, name)?.takeIf { groupName.invoke(it) == name } ?: return null
            }
            val stack = create(kind, nativeGroup, success) ?: return null
            require(kind.matches(stack, group, success)) { "AE returned a mismatched $kind reward" }
            presentFreshAdvancedItem(stack, if (kind == NativeAeKind.HOLY_WHITE_SCROLL) "LEGENDARY" else group)
        } catch (failure: ReflectiveOperationException) {
            logFailure(kind, failure)
            null
        } catch (failure: RuntimeException) {
            logFailure(kind, failure)
            null
        } catch (failure: LinkageError) {
            logFailure(kind, failure)
            null
        }
    }

    private fun logFailure(kind: NativeAeKind, failure: Throwable) {
        if (failureLogged.compareAndSet(false, true)) {
            val cause = (failure as? InvocationTargetException)?.targetException ?: failure
            Bukkit.getLogger().log(Level.WARNING, "ARC could not create the requested AdvancedEnchantments item $kind.", cause)
        }
    }

    companion object {
        private const val GROUP_CLASS = "net.advancedplugins.ae.enchanthandler.enchantments.AdvancedGroup"

        fun bind(provider: Plugin): AeNativeItemFactories? =
            try {
                val loader = provider.javaClass.classLoader
                fun load(name: String): Class<*> = Class.forName(name, false, loader)
                val group = load(GROUP_CLASS)
                val matchGroup = method(group, "matchGroup", group, String::class.java)
                val groupName = method(group, "getName", String::class.java, static = false)
                val factory = when (provider.description.version) {
                    "9.24.13", "9.24.15" -> legacyFactory(group, ::load)
                    "9.25.1" -> registryFactory(group, ::load)
                    else -> throw IllegalArgumentException("Unverified AE version")
                }
                ReflectiveAeNativeItemFactories(matchGroup, groupName, factory)
            } catch (failure: ReflectiveOperationException) {
                logIncompatibleSurface(failure)
                null
            } catch (failure: LinkageError) {
                logIncompatibleSurface(failure)
                null
            } catch (failure: RuntimeException) {
                logIncompatibleSurface(failure)
                null
            }

        private fun legacyFactory(group: Class<*>, load: (String) -> Class<*>): AeItemFactory {
            val stack = ItemStack::class.java
            val tinkerer = load("net.advancedplugins.ae.features.tinkerer.TinkererItems")
            val magic = method(tinkerer, "magicDustNonRandom", stack, group, Int::class.java)
            val white = method(load("net.advancedplugins.ae.items.WhiteScroll"), "make", stack)
            val other = load("net.advancedplugins.ae.items.OtherItems")
            val black = method(other, "BlackScroll", stack, Int::class.java)
            val randomizer = method(other, "RandomizationScroll", stack, group)
            val holy = method(load("net.advancedplugins.ae.items.HolyWhiteScroll"), "get", stack, Int::class.java)
            return { kind, tier, success ->
                when (kind) {
                    NativeAeKind.MAGIC_DUST -> magic.invoke(null, tier, success)
                    NativeAeKind.WHITE_SCROLL -> white.invoke(null)
                    NativeAeKind.BLACK_SCROLL -> black.invoke(null, success)
                    NativeAeKind.RANDOMIZATION_SCROLL -> randomizer.invoke(null, tier)
                    NativeAeKind.HOLY_WHITE_SCROLL -> holy.invoke(null, 1)
                } as? ItemStack
            }
        }

        private fun registryFactory(group: Class<*>, load: (String) -> Class<*>): AeItemFactory {
            val type = load("net.advancedplugins.ae.items.AEItemType")
            val types = NativeAeKind.entries.associateWith { type.getField(it.name).get(null) }
            val loader = load("net.advancedplugins.ae.items.ItemLoader")
            val context = load("net.advancedplugins.ae.items.ItemContext")
            // Core also declares optional Vault methods. Only resolve this exact descriptor.
            val current = MethodHandles.publicLookup().findStatic(
                load("net.advancedplugins.ae.Core"), "getItemLoader", MethodType.methodType(loader),
            )
            val empty = method(context, "of", context)
            val withGroup = method(context, "group", context, group, static = false)
            val withSuccess = method(context, "success", context, Int::class.javaObjectType, static = false)
            val create = method(loader, "create", ItemStack::class.java, type, context, static = false)
            return { kind, tier, success ->
                // ItemContext is immutable. Re-read the active registry after an AE reload.
                var request = empty.invoke(null)
                if (tier != null) request = withGroup.invoke(request, tier)
                if (success != null) request = withSuccess.invoke(request, success)
                create.invoke(current.invoke(), types.getValue(kind), request) as? ItemStack
            }
        }

        private fun method(
            owner: Class<*>,
            name: String,
            expectedReturn: Class<*>,
            vararg parameters: Class<*>,
            static: Boolean = true,
        ): Method {
            val method = owner.getMethod(name, *parameters)
            require(method.declaringClass === owner && Modifier.isStatic(method.modifiers) == static && method.returnType === expectedReturn) {
                "Unexpected AE method: ${owner.name}.$name"
            }
            return method
        }

        private fun logIncompatibleSurface(failure: Throwable) {
            Bukkit.getLogger().log(
                Level.WARNING,
                "ARC AdvancedEnchantments native rewards require the verified item-factory surface for ${VERIFIED_AE_PLUGIN_VERSIONS.joinToString()}; integration is disabled.",
                failure,
            )
        }
    }
}
