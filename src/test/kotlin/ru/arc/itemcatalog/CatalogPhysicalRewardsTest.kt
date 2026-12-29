package ru.arc.itemcatalog

import dev.lone.itemsadder.api.CustomStack
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.unmockkConstructor
import io.mockk.verify
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.NamespacedKey
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import ru.arc.economy.CurrencyMoneyEvidence
import ru.arc.mounts.api.ArcMountService
import org.bukkit.plugin.ServicePriority
import java.util.Optional
import ru.arc.economy.CurrencyWallet
import ru.arc.economy.RedisEconomyWallet
import ru.arc.hooks.RedisEcoHook
import ru.arc.treasure.core.Treasure
import ru.arc.treasure.core.Treasures
import ru.arc.treasure.core.TreasurePool
import ru.arc.treasure.core.TreasureConfig
import ru.arc.util.TextUtil
import ru.arc.paper.testing.MockBukkitTestRuntime
import ru.arc.hooks.HookRegistry
import java.util.UUID
import java.nio.file.Files
import java.util.Comparator
import java.util.concurrent.CompletableFuture

class CatalogPhysicalRewardsTest : StringSpec({
    "dungeon case keeps authored details and a single non-italic opening hint" {
        MockBukkitTestRuntime.open().use {
            val entry = RewardCatalogEntry(
                "dungeon_case_loot", "<#c99cff>Шкатулка со снаряжением из данжа",
                listOf("<#fff2df>Случайный предмет <#ffd67d>до 20-го уровня", "<#d6c2ff>Добыча привяжется к вам"),
                null, emptyList(), RewardCatalogSource.DungeonCase("loot_case"), CatalogIconStyle("CHEST"),
            )
            val settings = RewardCatalogSettings(
                true, "Награды", listOf(RewardCatalogCategory(
                    "rewards", "Награды", emptyList(), CatalogIconStyle("CHEST"), listOf(entry),
                )), RewardCatalogMessages.DEFAULT,
            )
            val meta = CatalogPhysicalRewards(settings).visualPreview(entry).itemMeta
            val lore = requireNotNull(meta.lore())
            (listOf(requireNotNull(meta.displayName())) + lore).forEach {
                it.decoration(TextDecoration.ITALIC) shouldBe TextDecoration.State.FALSE
            }
            lore.map(PlainTextComponentSerializer.plainText()::serialize) shouldBe listOf(
                "", "Случайный предмет до 20-го уровня", "Добыча привяжется к вам", "",
                "ПКМ — открыть шкатулку", "До открытия можно передать другу",
            )
        }
    }

    "sealed job talismans show one claim control before the actual booster exists" {
        MockBukkitTestRuntime.open().use {
            for ((pool, reward) in listOf("lootbox_boosts" to "focused_xp", "lootbox_boosts_premium" to "xp_20_3d")) {
                val entry = RewardCatalogEntry(
                    reward, "Талисман", listOf("Эффект", "Срок идёт и вне игры", "До активации можно передать"),
                    null, emptyList(), RewardCatalogSource.Treasure(pool, reward), CatalogIconStyle("IRON_INGOT"),
                )
                val settings = RewardCatalogSettings(
                    true, "Награды", listOf(RewardCatalogCategory(
                        "rewards", "Награды", emptyList(), CatalogIconStyle("CHEST"), listOf(entry),
                    )), RewardCatalogMessages.DEFAULT,
                )
                val lore = requireNotNull(CatalogPhysicalRewards(settings).visualPreview(entry).itemMeta.lore())
                lore.map(PlainTextComponentSerializer.plainText()::serialize) shouldBe
                    listOf("") + entry.description + listOf("", "ПКМ — получить талисман")
                lore.forEach { it.decoration(TextDecoration.ITALIC) shouldBe TextDecoration.State.FALSE }
                lore.last().toString().contains("arc.ui.control.rmb") shouldBe true
            }
        }
    }

    "personal map preview uses short fallback lore only when the entry has no description" {
        MockBukkitTestRuntime.open().use {
            fun mapEntry(description: List<String>) = RewardCatalogEntry(
                id = "weekly_personal_map",
                name = "Карта тайника",
                description = description,
                rarity = null,
                requires = emptyList(),
                source = RewardCatalogSource.PersonalMap(
                    "rewards",
                    "weekly_map_cache",
                    PersonalTreasureMapSearchPolicy("survival", "survival", 96, additionalWorlds = setOf("vanilla")),
                ),
                icon = CatalogIconStyle(Material.FILLED_MAP.name),
            )
            val settings = RewardCatalogSettings(
                enabled = true,
                title = "Награды",
                categories = listOf(
                    RewardCatalogCategory("rewards", "Награды", emptyList(), CatalogIconStyle("CHEST"), listOf(mapEntry(emptyList()))),
                ),
                messages = RewardCatalogMessages.DEFAULT,
            )

            val rewards = CatalogPhysicalRewards(settings)
            val fallbackLore = requireNotNull(rewards.visualPreview(mapEntry(emptyList())).itemMeta?.lore())
                .map(PlainTextComponentSerializer.plainText()::serialize)
            fallbackLore shouldBe listOf("Активируйте карту в мире выживания.", "Найдите отмеченное сокровище.")

            val configuredLore = requireNotNull(
                rewards.visualPreview(mapEntry(listOf("Активируйте карту в мире выживания.", "Найдите отмеченное сокровище."))).itemMeta?.lore(),
            ).map(PlainTextComponentSerializer.plainText()::serialize)
            configuredLore shouldBe listOf("Активируйте карту в мире выживания.", "Найдите отмеченное сокровище.")
        }
    }

    "particle certificates resolve on another backend without a local archive" {
        MockBukkitTestRuntime.open().use {
            mockkConstructor(ParticlePresetRewards::class)
            try {
                every { anyConstructed<ParticlePresetRewards>().ready("arc_rainbow") } returns true
                val entry = RewardCatalogEntry(
                    "rainbow", "Радуга", emptyList(), null, emptyList(),
                    RewardCatalogSource.ParticlePreset("arc_rainbow"), CatalogIconStyle("PAPER"),
                )
                val settings = RewardCatalogSettings(
                    true, "Каталог", listOf(RewardCatalogCategory(
                        "cosmetics", "Косметика", emptyList(), CatalogIconStyle("CHEST"), listOf(entry),
                    )), RewardCatalogMessages.DEFAULT,
                )
                val origin = CatalogPhysicalRewards(settings)
                val destination = CatalogPhysicalRewards(settings)
                val issued = requireNotNull(origin.materialization(entry))
                issued.sourceKey shouldBe "particle-preset:arc_rainbow"
                issued.providerFingerprint shouldBe "440acb7841be55d9974217521b2cbb7c3a9a160e4999e7e3893728199944b50e"
                destination.canMaterialize(issued.sourceKey) shouldBe true
                val spec = requireNotNull(destination.resolve(issued.sourceKey))
                spec.fingerprint.sha256 shouldBe issued.providerFingerprint
                spec.preview.itemMeta.lore().orEmpty().map(PlainTextComponentSerializer.plainText()::serialize) shouldBe
                    listOf(
                        "Выберите эффект в /menu гардероб",
                        "ПКМ с предметом в руке — получить награду.",
                        "Можно хранить и передавать до использования.",
                    )
                every { anyConstructed<ParticlePresetRewards>().ready("arc_rainbow") } returns false
                destination.canMaterialize(issued.sourceKey) shouldBe false
            } finally {
                unmockkConstructor(ParticlePresetRewards::class)
            }
        }
    }

    "VeinMiner native and frozen catalog sources dispatch the same fixed duration entitlement" {
        MockBukkitTestRuntime.open().use {
            mockkConstructor(VeinMinerAccessRewards::class)
            val root = Files.createTempDirectory("arc-catalog-veinminer")
            try {
                every { anyConstructed<VeinMinerAccessRewards>().ready(3) } returns true
                val player = mockk<Player>()
                val permanent = "VeinMiner already permanent"
                every { anyConstructed<VeinMinerAccessRewards>().canRedeem(player, 3) } returns permanent
                every { anyConstructed<VeinMinerAccessRewards>().redeem(player, 3) } returns
                    CompletableFuture.completedFuture(PhysicalRewardOutcome.Rejected(permanent))
                val entry = RewardCatalogEntry(
                    "veinminer_3d", "VeinMiner", emptyList(), null, emptyList(),
                    RewardCatalogSource.VeinMinerAccess(3), CatalogIconStyle("PAPER"),
                )
                val settings = RewardCatalogSettings(
                    true, "Каталог", listOf(RewardCatalogCategory(
                        "tools", "Инструменты", emptyList(), CatalogIconStyle("CHEST"), listOf(entry),
                    )), RewardCatalogMessages.DEFAULT,
                )
                val rewards = CatalogPhysicalRewards(settings)
                rewards.isVoucherSource(entry) shouldBe true
                val materialization = requireNotNull(rewards.materialization(entry))
                materialization.sourceKey shouldBe "veinminer-access:3"
                val native = requireNotNull(rewards.resolve(materialization.sourceKey))
                val otherBackend = CatalogPhysicalRewards(settings)
                otherBackend.canMaterialize(native.key) shouldBe true
                otherBackend.resolve(native.key)?.fingerprint shouldBe native.fingerprint
                rewards.canRedeem(player, native) shouldBe permanent
                rewards.redeem(player, native, UUID.randomUUID()).get() shouldBe PhysicalRewardOutcome.Rejected(permanent)

                val archive = FrozenPhysicalRewards(root)
                val archived = requireNotNull(archive.prepare(
                    native.key, FrozenPhysicalRecipe("veinminer-access", veinMinerDays = 3), native.preview,
                ))
                val frozenRewards = CatalogPhysicalRewards(settings.copy(categories = emptyList()), frozen = FrozenPhysicalRewards(root))
                val frozen = requireNotNull(frozenRewards.resolve(archived.sourceKey))
                frozenRewards.canMaterialize(frozen.key) shouldBe true
                frozenRewards.canRedeem(player, frozen) shouldBe permanent
                frozenRewards.redeem(player, frozen, UUID.randomUUID()).get() shouldBe PhysicalRewardOutcome.Rejected(permanent)
                verify(exactly = 2) { anyConstructed<VeinMinerAccessRewards>().redeem(player, 3) }

                every { anyConstructed<VeinMinerAccessRewards>().ready(3) } returns false
                otherBackend.canMaterialize(native.key) shouldBe false
                frozenRewards.canMaterialize(frozen.key) shouldBe false
            } finally {
                unmockkConstructor(VeinMinerAccessRewards::class)
                root.toFile().deleteRecursively()
            }
        }
    }

    "money vouchers report only the confirmed rounded wallet delta" {
        val player = mockk<Player>(relaxed = true)
        val playerId = UUID.randomUUID()
        val operationId = UUID.randomUUID()
        every { player.uniqueId } returns playerId
        val wallet = mockk<CurrencyWallet>()
        every { wallet.walletForCurrency("vault") } returns wallet
        every { wallet.available } returns true
        every { wallet.balanceMinor(playerId) } returns 700L
        every { wallet.deposit(playerId, 12346L, "arc-reward:$operationId", 700L) } returns
            CurrencyMoneyEvidence(true, true, 13046L)
        val service = CatalogPhysicalRewards(RewardCatalogSettings(false, "test", emptyList(), RewardCatalogMessages.DEFAULT), wallet)
        mockkObject(TreasureConfig.DefaultMessages)
        mockkStatic(TextUtil::class)
        try {
            every { TreasureConfig.DefaultMessages.moneyReceived } returns "paid %amount% coins"
            every { TextUtil.mm(any<String>()) } answers { Component.text(firstArg<String>()) }
            service.deposit(player, "vault", 123.456, operationId) shouldBe PhysicalRewardOutcome.Applied
            verify(exactly = 1) { player.sendMessage(Component.text("paid ${"%.2f".format(123.46)} coins")) }

            every { wallet.deposit(playerId, 12346L, "arc-reward:$operationId", 700L) } returns
                CurrencyMoneyEvidence(true, true, 13045L)
            (service.deposit(player, "vault", 123.456, operationId) is PhysicalRewardOutcome.Uncertain) shouldBe true
            every { wallet.deposit(playerId, 12346L, "arc-reward:$operationId", 700L) } returns
                CurrencyMoneyEvidence(false, false, 700L, "provider_unavailable")
            (service.deposit(player, "vault", 123.456, operationId) is PhysicalRewardOutcome.Rejected) shouldBe true
            verify(exactly = 1) { player.sendMessage(any<Component>()) }

            every { wallet.deposit(playerId, 12346L, "arc-reward:$operationId", 700L) } returns
                CurrencyMoneyEvidence(true, true, 13046L)
            every { player.sendMessage(any<Component>()) } throws IllegalStateException("disconnected")
            service.deposit(player, "vault", 123.456, operationId) shouldBe PhysicalRewardOutcome.Applied
        } finally {
            unmockkStatic(TextUtil::class)
            unmockkObject(TreasureConfig.DefaultMessages)
        }
    }

    "catalog does not instantiate the optional RedisEconomy adapter without its hook" {
        val previousHook = HookRegistry.redisEcoHook
        mockkConstructor(RedisEconomyWallet::class)
        try {
            HookRegistry.redisEcoHook = null
            every { anyConstructed<RedisEconomyWallet>().walletForCurrency("vault") } returns null

            val service = CatalogPhysicalRewards(
                RewardCatalogSettings(false, "test", emptyList(), RewardCatalogMessages.DEFAULT),
            )
            (service.deposit(mockk(), "vault", 1.0, UUID.randomUUID()) is PhysicalRewardOutcome.Rejected) shouldBe true

            verify(exactly = 0) { anyConstructed<RedisEconomyWallet>().walletForCurrency("vault") }
        } finally {
            HookRegistry.redisEcoHook = previousHook
            unmockkConstructor(RedisEconomyWallet::class)
        }
    }

    "catalog resolves a RedisEconomy hook that becomes available after construction" {
        val previousHook = HookRegistry.redisEcoHook
        mockkConstructor(RedisEconomyWallet::class)
        try {
            HookRegistry.redisEcoHook = null
            val service = CatalogPhysicalRewards(
                RewardCatalogSettings(false, "test", emptyList(), RewardCatalogMessages.DEFAULT),
            )
            HookRegistry.redisEcoHook = RedisEcoHook { null }
            every { anyConstructed<RedisEconomyWallet>().walletForCurrency("vault") } returns null

            (service.deposit(mockk(), "vault", 1.0, UUID.randomUUID()) is PhysicalRewardOutcome.Rejected) shouldBe true

            verify(exactly = 1) { anyConstructed<RedisEconomyWallet>().walletForCurrency("vault") }
        } finally {
            HookRegistry.redisEcoHook = previousHook
            unmockkConstructor(RedisEconomyWallet::class)
        }
    }

    "token cheques bind the exact configured currency and nominal" {
        CatalogPhysicalRewards.tokenAmount(Treasure.Command(listOf("rediseconomy:balance %player% tokens give 3 arc-lootbox-catalog"))) shouldBe 3L
        CatalogPhysicalRewards.tokenAmount(Treasure.Command(listOf("rediseconomy:balance %player% vault give 3 arc-lootbox-catalog"))) shouldBe null
        CatalogPhysicalRewards.tokenAmount(Treasure.Command(listOf("rediseconomy:balance %player% tokens give 3 arc-lootbox-catalog", "say extra"))) shouldBe null
    }

    "token redemption credits only tokens and requires a matching receipt" {
        val playerId = UUID.randomUUID()
        val operationId = UUID.randomUUID()
        val player = mockk<Player>()
        every { player.uniqueId } returns playerId
        val wallet = mockk<CurrencyWallet>()
        val tokens = mockk<CurrencyWallet>()
        every { wallet.walletForCurrency("tokens") } returns tokens
        every { tokens.available } returns true
        every { tokens.balanceMinor(playerId) } returns 700L
        every { tokens.deposit(playerId, 300L, "arc-reward:$operationId", 700L) } returns CurrencyMoneyEvidence(true, true, 1000L)
        val service = CatalogPhysicalRewards(RewardCatalogSettings(false, "test", emptyList(), RewardCatalogMessages.DEFAULT), wallet)
        service.deposit(player, "tokens", 3.0, operationId) shouldBe PhysicalRewardOutcome.Applied
        verify(exactly = 0) { wallet.deposit(any(), any(), any(), any()) }
        verify(exactly = 1) { tokens.deposit(playerId, 300L, "arc-reward:$operationId", 700L) }

        every { tokens.deposit(playerId, 300L, "arc-reward:$operationId", 700L) } returns CurrencyMoneyEvidence(null, true, null, "provider_threw")
        (service.deposit(player, "tokens", 3.0, operationId) is PhysicalRewardOutcome.Uncertain) shouldBe true

        every { tokens.deposit(playerId, 300L, "arc-reward:$operationId", 700L) } returns CurrencyMoneyEvidence(false, false, 700L, "provider_unavailable")
        (service.deposit(player, "tokens", 3.0, operationId) is PhysicalRewardOutcome.Rejected) shouldBe true
    }

    "uses the optional ItemsAdder stack only for visual preview and falls back to the icon" {
        MockBukkitTestRuntime.open().use {
            val poolId = "catalog-preview-${UUID.randomUUID()}"
            val pool = TreasurePool(
                poolId,
                treasures = listOf(
                    Treasure.Item(ItemStack(Material.DIAMOND), id = "custom"),
                    Treasure.Item(ItemStack(Material.EMERALD), id = "fallback"),
                ),
            )
            val customEntry = RewardCatalogEntry(
                id = "custom",
                name = "Монета",
                description = emptyList(),
                rarity = null,
                requires = emptyList(),
                source = RewardCatalogSource.Treasure(poolId, "custom"),
                icon = CatalogIconStyle(Material.PAPER.name, 777),
                previewItemsAdder = "iageneric:coin",
            )
            val fallbackEntry = customEntry.copy(
                id = "fallback",
                name = "Камень",
                source = RewardCatalogSource.Treasure(poolId, "fallback"),
                previewItemsAdder = "missing:item",
            )
            val settings = RewardCatalogSettings(
                enabled = true,
                title = "Каталог",
                categories = listOf(
                    RewardCatalogCategory(
                        id = "common",
                        name = "Обычные",
                        description = emptyList(),
                        icon = CatalogIconStyle(Material.CHEST.name),
                        entries = listOf(customEntry, fallbackEntry),
                    ),
                ),
                messages = RewardCatalogMessages.DEFAULT,
            )
            val customStack = ItemStack(Material.GOLD_NUGGET)
            val handle = mockk<CustomStack>(relaxed = true)
            every { handle.itemStack } returns customStack
            mockkObject(Treasures)
            mockkStatic(CustomStack::class)
            every { Treasures.getPool(poolId) } returns pool
            every { CustomStack.getInstance(any()) } answers {
                if (firstArg<String>() == "iageneric:coin") handle else null
            }
            try {
                val service = CatalogPhysicalRewards(settings)
                val customPreview = service.visualPreview(customEntry)
                customPreview.type shouldBe Material.GOLD_NUGGET

                val fallbackPreview = service.visualPreview(fallbackEntry)
                fallbackPreview.type shouldBe Material.PAPER
                fallbackPreview.itemMeta?.customModelData shouldBe 777

                // The physical resolver retains the inert icon preview; the
                // ItemsAdder stack is available only through visualPreview.
                val physicalPreview = requireNotNull(service.resolve(service.key(customEntry))).preview
                physicalPreview.type shouldBe Material.PAPER
                physicalPreview.itemMeta?.customModelData shouldBe 777
            } finally {
                unmockkStatic(CustomStack::class)
                unmockkObject(Treasures)
            }
        }
    }

    "uses the configured furniture model for the issued voucher and keeps ItemsAdder identity out" {
        MockBukkitTestRuntime.open().use {
            val packageId = "catalog-furniture-icon-${UUID.randomUUID()}"
            val itemId = "elitecreatures:jf1_bird_house"
            val entry = RewardCatalogEntry(
                id = "japanese_furniture",
                name = "Пак мебели · Японский дом",
                description = emptyList(),
                rarity = null,
                requires = emptyList(),
                source = RewardCatalogSource.FurniturePackage(packageId),
                icon = CatalogIconStyle(Material.PAPER.name, 10992),
                previewItemsAdder = itemId,
            )
            val settings = RewardCatalogSettings(
                enabled = true,
                title = "Каталог",
                categories = listOf(
                    RewardCatalogCategory(
                        id = "furniture",
                        name = "Мебель",
                        description = emptyList(),
                        icon = CatalogIconStyle(Material.CHEST.name),
                        entries = listOf(entry),
                    ),
                ),
                messages = RewardCatalogMessages.DEFAULT,
                packages = mapOf(packageId to RewardFurniturePackage("Японский дом", listOf(itemId))),
            )
            val furniture = ItemStack(Material.PAPER).apply {
                editMeta { meta ->
                    meta.setCustomModelData(10992)
                    meta.persistentDataContainer.set(
                        NamespacedKey("itemsadder", "id"),
                        PersistentDataType.STRING,
                        itemId,
                    )
                }
            }
            val handle = mockk<CustomStack>(relaxed = true)
            every { handle.itemStack } returns furniture
            mockkStatic(CustomStack::class)
            every { CustomStack.getInstance(any()) } answers {
                if (firstArg<String>() == itemId) handle else null
            }
            try {
                val service = CatalogPhysicalRewards(settings)

                val visualPreview = service.visualPreview(entry)
                visualPreview.type shouldBe Material.PAPER
                visualPreview.itemMeta?.customModelData shouldBe 10992
                visualPreview.itemMeta?.persistentDataContainer?.keys?.any {
                    it.namespace.equals("itemsadder", ignoreCase = true)
                } shouldBe true

                val issuedVoucherPreview = requireNotNull(service.resolve(service.key(entry))).preview
                issuedVoucherPreview.type shouldBe Material.PAPER
                issuedVoucherPreview.itemMeta?.customModelData shouldBe 10992
                issuedVoucherPreview.itemMeta?.persistentDataContainer?.keys?.any {
                    it.namespace.equals("itemsadder", ignoreCase = true)
                } shouldBe false
            } finally {
                unmockkStatic(CustomStack::class)
            }
        }
    }

    "collection seals archive all choices with an inert preview and reject partial snapshots" {
        MockBukkitTestRuntime.open().use {
            val poolId = "catalog-seal-${UUID.randomUUID()}"
            val diamond = Treasure.Item(ItemStack(Material.DIAMOND), id = "diamond")
            val emerald = Treasure.Item(ItemStack(Material.EMERALD), id = "emerald")
            val pool = TreasurePool(poolId, treasures = listOf(diamond, emerald))
            mockkObject(Treasures)
            every { Treasures.getPool(poolId) } returns pool
            val targetEntries = listOf(
                RewardCatalogEntry("diamond", null, emptyList(), null, emptyList(), RewardCatalogSource.Treasure(poolId, diamond.id), null),
                RewardCatalogEntry("emerald", null, emptyList(), null, emptyList(), RewardCatalogSource.Treasure(poolId, emerald.id), null),
            )
            val target = RewardCatalogCategory(
                "set_frost", "Морозный комплект", emptyList(), CatalogIconStyle(Material.PAPER.name), targetEntries,
            )
            val seal = RewardCatalogEntry(
                "seal", "Полный комплект", emptyList(), null, emptyList(), RewardCatalogSource.Seal(target.id), CatalogIconStyle(Material.PAPER.name),
            )
            fun settings(collection: RewardCatalogCategory) = RewardCatalogSettings(
                enabled = true,
                title = "Каталог",
                categories = listOf(collection, RewardCatalogCategory("case", "Кейс", emptyList(), CatalogIconStyle(Material.CHEST.name), listOf(seal), rolls = 1)),
                messages = RewardCatalogMessages.DEFAULT,
            )
            val root = Files.createTempDirectory("arc-catalog-seal")
            try {
                val archive = FrozenPhysicalRewards(root)
                val service = CatalogPhysicalRewards(
                    settings(target),
                    frozen = archive,
                    sealStack = { categoryId, _ -> CollectionSealIdentity.mark(ItemStack(Material.PAPER), categoryId) },
                )
                service.isVoucherSource(seal) shouldBe true
                service.key(seal) shouldBe "seal:set_frost"
                service.materialization(seal) shouldBe null
                persistPhysicalArchivesForTest(service) shouldBe true
                val materialization = requireNotNull(service.materialization(seal))
                val record = requireNotNull(archive.find("frozen:${materialization.providerFingerprint}"))
                record.recipe.sealItems?.size shouldBe 2
                CollectionSealIdentity.categoryId(archive.preview(record)) shouldBe null
                val archivedCategory = materialization.sourceKey
                archivedCategory shouldBe requireNotNull(archive.archivedCategoryId(record.key))
                val sealStack = requireNotNull(service.createSealStack(archivedCategory))
                CollectionSealIdentity.categoryId(sealStack) shouldBe archivedCategory
                service.archivedSeal(archivedCategory)?.choices?.size shouldBe 2
                val emptySettings = settings(target).copy(categories = emptyList())
                val reloaded = CatalogPhysicalRewards(emptySettings, frozen = FrozenPhysicalRewards(root))
                val controller = RewardCatalogGuiController(
                    emptySettings, "arc.test",
                    physicalCreateKey = reloaded::createSealStack,
                )
                val reference = ru.arc.paper.api.ArcItemMaterializationReference.FreshVoucher(
                    ru.arc.paper.api.ArcItemMaterializationRequest("case", "seal"),
                    materialization.providerFingerprint, archivedCategory,
                )
                val minted = requireNotNull(controller.materializeCaseReward(reference)).single()
                CollectionSealIdentity.categoryId(minted) shouldBe archivedCategory
                controller.materializeCaseReward(reference.copy(providerFingerprint = "wrong")) shouldBe null
                reloaded.archivedSeal(archivedCategory)?.choices?.map { it.type } shouldBe listOf(Material.DIAMOND, Material.EMERALD)

                val unavailable = target.copy(
                    entries = targetEntries + RewardCatalogEntry(
                        "missing", null, emptyList(), null, emptyList(), RewardCatalogSource.Treasure(poolId, "missing"), null,
                    ),
                )
                val unavailableService = CatalogPhysicalRewards(
                    settings(unavailable),
                    frozen = FrozenPhysicalRewards(root),
                    sealStack = { categoryId, _ -> CollectionSealIdentity.mark(ItemStack(Material.PAPER), categoryId) },
                )
                persistPhysicalArchivesForTest(unavailableService) shouldBe true
                unavailableService.materialization(seal) shouldBe null
            } finally {
                Files.walk(root).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists) }
                unmockkObject(Treasures)
            }
        }
    }

    "a late optional provider is captured without delaying healthy vouchers or republishing them" {
        MockBukkitTestRuntime.open().use { paper ->
            val root = Files.createTempDirectory("arc-catalog-provider-retry")
            var lateProviderAvailable = false
            val provider = mockk<ArcMountService>()
            val plugin = paper.createSimplePlugin("ArcMounts")
            paper.server.servicesManager.register(ArcMountService::class.java, provider, plugin, ServicePriority.Normal)
            every { provider.rewardPreview(any()) } answers {
                val id = firstArg<String>()
                if (id == "late" && !lateProviderAvailable) Optional.empty() else Optional.of(ItemStack(Material.SADDLE))
            }
            try {
                fun mountEntry(id: String) = RewardCatalogEntry(
                    id = id,
                    name = id,
                    description = emptyList(),
                    rarity = null,
                    requires = emptyList(),
                    source = RewardCatalogSource.Mount(id),
                    icon = CatalogIconStyle(Material.SADDLE.name),
                )
                val healthy = mountEntry("healthy")
                val late = mountEntry("late")
                val settings = RewardCatalogSettings(
                    enabled = true,
                    title = "Каталог",
                    categories = listOf(
                        RewardCatalogCategory("mounts", "Маунты", emptyList(), CatalogIconStyle("CHEST"), listOf(healthy, late)),
                    ),
                    messages = RewardCatalogMessages.DEFAULT,
                )
                val publishedFingerprints = mutableListOf<String>()
                val shared = object : SharedPhysicalRewardArchiveRepository {
                    override fun publishBatch(records: List<FrozenPhysicalRewardRecord>): CompletableFuture<Unit> {
                        publishedFingerprints += records.map(FrozenPhysicalRewardRecord::fingerprint)
                        return CompletableFuture.completedFuture(Unit)
                    }

                    override fun fetch(fingerprint: String): CompletableFuture<ByteArray?> =
                        CompletableFuture.completedFuture(null)

                    override fun status() = SharedPhysicalRewardArchiveStatus(ready = true)
                    override fun close() = Unit
                }
                val rewards = CatalogPhysicalRewards(settings, frozen = FrozenPhysicalRewards(root))

                val firstCapture = requireNotNull(rewards.capturePhysicalArchives())
                firstCapture.snapshots.size shouldBe 1
                rewards.pendingArchiveSourceCount() shouldBe 1
                rewards.persistPhysicalArchives(firstCapture, shared).failureCause shouldBe null
                val healthyMaterialization = requireNotNull(rewards.materialization(healthy))
                rewards.materialization(late) shouldBe null
                publishedFingerprints.size shouldBe 1

                lateProviderAvailable = true
                val retryCapture = requireNotNull(rewards.capturePhysicalArchives())
                retryCapture.snapshots.size shouldBe 1
                rewards.pendingArchiveSourceCount() shouldBe 0
                rewards.persistPhysicalArchives(retryCapture, shared).failureCause shouldBe null

                rewards.materialization(healthy) shouldBe healthyMaterialization
                rewards.materialization(late)?.sourceKey shouldBe "frozen:${publishedFingerprints.last()}"
                publishedFingerprints.size shouldBe 2
                publishedFingerprints.distinct().size shouldBe 2
            } finally {
                paper.server.servicesManager.unregisterAll(plugin)
                Files.walk(root).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach(Files::deleteIfExists) }
            }
        }
    }
})
