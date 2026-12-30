package ru.arc.hooks.citizens

import net.citizensnpcs.api.CitizensAPI
import net.citizensnpcs.api.ai.speech.event.NPCSpeechEvent
import net.citizensnpcs.api.event.NPCDespawnEvent
import net.citizensnpcs.api.event.NPCRemoveEvent
import net.citizensnpcs.api.event.NPCSpawnEvent
import net.citizensnpcs.api.npc.NPC
import net.citizensnpcs.api.npc.NPC.NPCUpdate
import net.citizensnpcs.trait.HologramTrait
import net.citizensnpcs.trait.text.Text
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.minimessage.MiniMessage
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import org.bukkit.Bukkit
import org.bukkit.Color
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.entity.Display
import org.bukkit.entity.Entity
import org.bukkit.entity.TextDisplay
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.util.Transformation
import org.joml.AxisAngle4f
import org.joml.Vector3f
import ru.arc.core.ScheduledTask
import ru.arc.core.LifecycleTaskScope
import ru.arc.core.TaskScheduler
import ru.arc.core.Tasks
import ru.arc.paper.menu.DialogHeading
import ru.arc.ui.ControlIcons
import ru.arc.util.Common
import ru.arc.util.Logging.info
import ru.arc.util.Logging.warn
import java.util.UUID

/** Last observed live layers and cumulative lifecycle counts, without querying Bukkit. */
internal data class NpcHologramDebugSnapshot(
    val stacks: Int,
    val activeLayers: Int,
    val createdLayers: Long,
    val invalidatedLayers: Long,
    val rejectedSpawns: Long,
)

internal fun npcHologramSource(
    presentation: NpcPresentation,
    hiddenTemporarily: Boolean,
): NpcHologramSource = NpcHologramSource(
    name = presentation.name.takeIf { presentation.nameVisible && !hiddenTemporarily },
    lines = presentation.lines,
    lineHeight = presentation.lineHeight,
    viewRange = presentation.viewRange,
)

internal fun updatedTemporaryNameHideOwners(owners: Set<String>, owner: String, hidden: Boolean): Set<String> =
    if (hidden) owners + owner else owners - owner

/**
 * One ARC-owned presentation stack per Citizens NPC: name plus one body layer.
 * Permanent lines and temporary speech reuse the body display, so they cannot
 * overlap. Components are parsed only when content changes; the hot loop only
 * expires bubbles and follows moving NPCs.
 */
internal class ArcNpcHologramService(
    private var config: ArcNpcHologramConfig,
    private val store: NpcPresentationStore,
    scheduler: TaskScheduler = Tasks.scheduler,
) : Listener, AutoCloseable {
    companion object {
        const val DISPLAY_TAG = "arc_npc_hologram"
        private const val NAME_TAG = "arc_npc_hologram_name"
        private const val BODY_TAG = "arc_npc_hologram_body"
        private const val BACKUP_KEY = "arc_npc_hologram_backup_v1"
        private const val DEFAULT_LINE_HEIGHT = 0.25
        private const val DEFAULT_VIEW_RANGE = -1
        private val SPEECH_NEWLINE = Regex("<br>|\\n")
        private val HEADER_COLOR = TextColor.color(0xE8C383)
        private val LABEL_COLOR = TextColor.color(0x9AA8B7)
        private val VALUE_COLOR = TextColor.color(0xE6EDF3)
    }

    private data class Backup(
        val hadHologram: Boolean,
        val hologramLines: List<String>,
        val lineHeight: Double,
        val viewRange: Int,
        val nameplateValue: String,
        val speechBubbles: Boolean?,
        val sendTextToChat: Boolean?,
        val forceNameVisible: Boolean? = null,
    )

    private class RejectedSpawn(val world: World, val chunkX: Int, val chunkZ: Int, val retryAt: Long)

    private class Layer(val tag: String) {
        var display: TextDisplay? = null
        var rejected: RejectedSpawn? = null
    }

    private class Stack(
        val npcId: Int,
        val npcUuid: UUID,
        val state: NpcHologramState,
        var presentation: NpcPresentation,
        val name: Layer = Layer(NAME_TAG),
        val body: Layer = Layer(BODY_TAG),
        var nameComponent: Component? = null,
        var sourceBodyComponent: Component? = null,
        var bubbleBodyComponent: Component? = null,
    )

    private val stacks = mutableMapOf<Int, Stack>()
    private var catalog = store.load()
    private val temporaryNameHideOwners = mutableMapOf<UUID, Set<String>>()
    private val tasks = LifecycleTaskScope(scheduler)
    private val warned = mutableSetOf<String>()
    private val speechBridges = mutableSetOf<Int>()
    private val legacy = LegacyComponentSerializer.builder().character('&').hexColors().build()
    private val miniMessage = MiniMessage.miniMessage()
    private var followTask: ScheduledTask? = null
    private var reconcileTask: ScheduledTask? = null
    private var closed = false
    private var reconciliationReported = false
    private var followSequence = 0L
    private var activeLayers = 0
    private var createdLayers = 0L
    private var invalidatedLayers = 0L
    private var rejectedSpawns = 0L

    fun debugSnapshot() = NpcHologramDebugSnapshot(
        stacks.size, activeLayers, createdLayers, invalidatedLayers, rejectedSpawns,
    )

    fun start() {
        if (followTask != null || !config.enabled) return
        closed = false
        removeAbandonedDisplays()
        startTasks()
        tasks.runLater(1L) { reconcileAll() }
    }

    fun reload(next: ArcNpcHologramConfig) {
        val replacement = store.load()
        catalog = replacement
        config = next
        tasks.restart()
        followTask = null
        reconcileTask = null
        stacks.values.forEach { stack ->
            removeDisplays(stack)
            // A font override can change even when Citizens has the same source text.
            if (next.enabled) renderSource(stack)
        }
        reconciliationReported = false
        if (config.enabled) {
            closed = false
            startTasks()
            tasks.runLater(1L) { reconcileAll() }
        } else {
            clearStacks()
        }
    }

    fun reconcileAll() {
        if (closed || !config.enabled) return
        val registry = runCatching { CitizensAPI.getNPCRegistry() }.getOrNull() ?: return
        val npcs = registry.toList()
        // Persist the complete migration before touching any native presentation.
        importPresentations(npcs)
        val seen = mutableSetOf<Int>()
        npcs.forEach { npc ->
            seen += npc.id
            reconcile(npc)
        }
        stacks.keys.toList().filterNot(seen::contains).forEach(::removeStackOnly)
        if (!reconciliationReported) {
            reconciliationReported = true
            info(
                "ARC_NPC_HOLOGRAM phase=RECONCILED registered={} managed={} speech_bridges={}",
                seen.size,
                stacks.size,
                speechBridges.size,
            )
        }
    }

    fun showTemporaryBubble(id: Int, lines: List<String>, ttlTicks: Int): Boolean =
        showTemporaryBubble(id, lines, ttlTicks, owner = null)

    fun showTemporaryBubble(id: Int, lines: List<String>, ttlTicks: Int, owner: String?): Boolean {
        if (closed || !config.enabled) return false
        val visible = lines.map(String::trim).filter(String::isNotEmpty)
        if (visible.isEmpty()) return false
        val npc = CitizensAPI.getNPCRegistry().getById(id) ?: return false
        val stack = stackFor(npc) ?: return false
        stack.state.showBubble(visible, ttlTicks, owner)
        stack.bubbleBodyComponent = npcSpeechComponent(visible.map(::parseRaw), VALUE_COLOR)
        updateDisplays(stack, npc, refreshText = true)
        return true
    }

    fun clearTemporaryBubble(id: Int, owner: String): Boolean {
        if (closed || !config.enabled) return false
        val stack = stacks[id] ?: return false
        if (!stack.state.clearBubble(owner)) return false
        stack.bubbleBodyComponent = null
        val npc = CitizensAPI.getNPCRegistry().getById(id) ?: return true
        updateDisplays(stack, npc, refreshText = true)
        return true
    }

    fun setNameHiddenTemporarily(id: Int, owner: String, hidden: Boolean): Boolean {
        require(owner.isNotBlank() && owner.length <= 64) { "temporary name-hide owner is invalid" }
        if (closed) return false
        val npc = CitizensAPI.getNPCRegistry().getById(id) ?: return false
        if (hidden && !config.enabled) return false
        val stack = if (config.enabled) stackFor(npc) else null
        val current = temporaryNameHideOwners[npc.uniqueId].orEmpty()
        val replacement = updatedTemporaryNameHideOwners(current, owner, hidden)
        if (replacement == current) return true
        if (replacement.isEmpty()) temporaryNameHideOwners.remove(npc.uniqueId)
        else temporaryNameHideOwners[npc.uniqueId] = replacement
        if (stack != null) applyPresentation(stack, npc)
        return true
    }

    fun hasTemporaryBubble(id: Int): Boolean = stacks[id]?.state?.bubbleActive() == true

    fun patchHologram(npc: NPC, lines: List<String>? = null, lineHeight: Double? = null, viewRange: Int? = null): Boolean {
        val stack = stackFor(npc) ?: return false
        val authored = lines?.let { resolveNpcHologramPresentation(it, npc.rawName) }
        updatePresentation(npc, stack, stack.presentation.copy(
            hasHologram = true,
            name = authored?.takeIf { it.nameFromAuthoredLine }?.name ?: stack.presentation.name,
            lines = authored?.lines ?: stack.presentation.lines,
            lineHeight = lineHeight ?: stack.presentation.lineHeight,
            viewRange = viewRange ?: stack.presentation.viewRange,
        ))
        return true
    }

    fun clearHologram(npc: NPC): Boolean {
        val stack = stackFor(npc) ?: return false
        updatePresentation(npc, stack, stack.presentation.copy(hasHologram = false, lines = emptyList()))
        return true
    }

    fun patchNameplate(npc: NPC, mode: String): Boolean {
        val stack = stackFor(npc) ?: return false
        val normalized = mode.lowercase()
        updatePresentation(npc, stack, stack.presentation.copy(nameVisible = normalized !in setOf("false", "hidden")))
        return true
    }

    fun patchName(npc: NPC, name: String): Boolean {
        val stack = stackFor(npc) ?: return false
        updatePresentation(npc, stack, stack.presentation.copy(name = name))
        return true
    }

    fun desiredName(npc: NPC): String? = catalog[npc.uniqueId]?.presentation?.name
    fun isManaged(npc: NPC): Boolean = catalog.containsKey(npc.uniqueId)
    fun desiredNameplate(npc: NPC): String? = catalog[npc.uniqueId]?.presentation?.nameVisible?.toString()
    fun desiredSpeechBubbles(npc: NPC): Boolean? = catalog[npc.uniqueId]?.presentation?.speechBubbles

    fun onTextPatched(npc: NPC, desiredSpeechBubbles: Boolean?) {
        val stack = stackFor(npc) ?: return
        val text = npc.getTraitNullable(Text::class.java)
        val desired = desiredSpeechBubbles ?: stack.presentation.speechBubbles
        updatePresentation(npc, stack, stack.presentation.copy(
            speechBubbles = desired,
            sendTextToChat = stack.presentation.sendTextToChat ?: text?.sendTextToChat(),
        ))
        when {
            desired != true -> unbridgeSpeech(npc, text, stack.presentation.sendTextToChat)
            text == null -> speechBridges.remove(npc.id)
            else -> bridgeSpeech(npc, text)
        }
    }

    fun summary(npc: NPC): Map<String, Any?>? {
        val presentation = catalog[npc.uniqueId]?.presentation ?: return null
        if (!presentation.hasHologram) return null
        return linkedMapOf(
            "lines" to presentation.lines,
            "lineHeight" to presentation.lineHeight,
            "viewRange" to presentation.viewRange,
        )
    }

    @EventHandler
    fun onSpawn(event: NPCSpawnEvent) {
        if (!isPrimaryNpc(event.npc)) return
        tasks.runLater(1L) {
            importPresentations(listOf(event.npc))
            stacks[event.npc.id]?.let {
                resetRejectedLayer(it.name)
                resetRejectedLayer(it.body)
            }
            reconcile(event.npc)
        }
    }

    @EventHandler
    fun onDespawn(event: NPCDespawnEvent) {
        if (!isPrimaryNpc(event.npc)) return
        stacks[event.npc.id]?.let(::removeDisplays)
    }

    @EventHandler
    fun onRemove(event: NPCRemoveEvent) {
        if (!isPrimaryNpc(event.npc)) return
        temporaryNameHideOwners.remove(event.npc.uniqueId)
        removeStackOnly(event.npc.id)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onSpeech(event: NPCSpeechEvent) {
        if (!isPrimaryNpc(event.npc)) return
        if (event.npc.id !in speechBridges) return
        showTemporaryBubble(
            event.npc.id,
            SPEECH_NEWLINE.split(event.context.message),
            config.speechDurationTicks,
        )
        if (npcSpeechBridgeCancelsChat(stacks[event.npc.id]?.presentation?.sendTextToChat)) event.isCancelled = true
    }

    override fun close() {
        if (closed) return
        closed = true
        tasks.close()
        followTask = null
        reconcileTask = null
        clearStacks()
        temporaryNameHideOwners.clear()
        warned.clear()
        reconciliationReported = false
    }

    private fun startTasks() {
        followTask = tasks.runTimer(config.followIntervalTicks, config.followIntervalTicks) { tickStacks() }
        reconcileTask = tasks.runTimer(config.reconcileIntervalTicks, config.reconcileIntervalTicks) { reconcileAll() }
    }

    private fun reconcile(npc: NPC): Stack? {
        if (closed || !config.enabled) return null
        val record = catalog[npc.uniqueId] ?: return null
        val trait = npc.getTraitNullable(HologramTrait::class.java)
        if (trait != null && hasUnsupportedRenderer(trait)) {
            removeStackOnly(npc.id, forgetNameHides = false)
            warnOnce("renderer:${npc.id}", "ARC NPC hologram reconciliation skipped NPC {}: custom/item Citizens renderer remains native", npc.id)
            return null
        }
        if (stacks[npc.id]?.npcUuid?.let { it != npc.uniqueId } == true) removeStackOnly(npc.id)
        val stack = stacks.getOrPut(npc.id) {
            Stack(npc.id, npc.uniqueId, NpcHologramState(), record.presentation)
        }
        stack.presentation = record.presentation
        hideNativeNameplate(npc)
        // Citizens may reattach this trait at spawn. Keep it empty: removeTrait
        // invokes run() and unregisters listeners, causing repeated spawn churn.
        if (trait != null) {
            if (trait.lines.isNotEmpty()) trait.clear()
            if (trait.nameRenderer != null) trait.onDespawn()
        }
        val text = npc.getTraitNullable(Text::class.java)
        if (record.presentation.speechBubbles == true && text != null) bridgeSpeech(npc, text)
        else unbridgeSpeech(npc, text, record.presentation.sendTextToChat)
        applyPresentation(stack, npc)
        return stack
    }

    private fun importPresentations(npcs: List<NPC>) {
        val additions = linkedMapOf<UUID, NpcPresentationRecord>()
        npcs.filterNot { it.uniqueId in catalog }.forEach { npc ->
            val trait = npc.getTraitNullable(HologramTrait::class.java)
            if (trait != null && hasUnsupportedRenderer(trait)) {
                warnOnce("renderer:${npc.id}", "ARC NPC hologram migration skipped NPC {}: custom/item Citizens renderer remains native", npc.id)
                return@forEach
            }
            val raw = npc.data().get<String>(BACKUP_KEY, "").takeIf(String::isNotBlank)
            val backup = if (raw == null) captureBackup(npc, trait, npc.getTraitNullable(Text::class.java)) else {
                try {
                    requireNotNull(Common.gson.fromJson(raw, Backup::class.java)).also {
                        requireNotNull(it.hologramLines).forEach(::requireNotNull)
                        requireNotNull(it.nameplateValue)
                    }
                } catch (failure: Exception) {
                    warnOnce("backup:${npc.id}", "ARC NPC hologram migration skipped NPC {}: invalid legacy backup", npc.id)
                    return@forEach
                }
            }
            val resolved = resolveNpcHologramPresentation(backup.hologramLines, npc.rawName)
            additions[npc.uniqueId] = NpcPresentationRecord(
                npcId = npc.id,
                presentation = NpcPresentation(
                    name = resolved.name,
                    nameVisible = backup.forceNameVisible ?: (resolved.nameFromAuthoredLine || backup.nameplateValue !in setOf("false", "hidden")),
                    lines = resolved.lines,
                    lineHeight = backup.lineHeight,
                    viewRange = backup.viewRange,
                    hasHologram = backup.hadHologram,
                    speechBubbles = backup.speechBubbles,
                    sendTextToChat = backup.sendTextToChat,
                ),
                legacyBackup = raw ?: Common.gson.toJson(backup),
            )
        }
        if (additions.isEmpty()) return
        val replacement = catalog + additions
        store.save(replacement)
        catalog = replacement
    }

    private fun updatePresentation(npc: NPC, stack: Stack, presentation: NpcPresentation) {
        val existing = catalog.getValue(npc.uniqueId)
        if (existing.presentation != presentation) {
            val replacement = catalog + (npc.uniqueId to existing.copy(presentation = presentation))
            store.save(replacement)
            catalog = replacement
        }
        stack.presentation = presentation
        applyPresentation(stack, npc)
    }

    private fun captureBackup(npc: NPC, trait: HologramTrait?, text: Text?): Backup = Backup(
        hadHologram = trait != null,
        hologramLines = trait?.lines?.toList().orEmpty(),
        lineHeight = trait?.lineHeight ?: DEFAULT_LINE_HEIGHT,
        viewRange = trait?.viewRange ?: DEFAULT_VIEW_RANGE,
        nameplateValue = nativeNameplateValue(npc),
        speechBubbles = text?.useSpeechBubbles(),
        sendTextToChat = text?.sendTextToChat(),
    )

    private fun applyPresentation(stack: Stack, npc: NPC) {
        val presentation = stack.presentation
        val source = npcHologramSource(
            presentation,
            hiddenTemporarily = !temporaryNameHideOwners[stack.npcUuid].isNullOrEmpty(),
        )
        val sourceChanged = stack.state.apply(source)
        if (sourceChanged) renderSource(stack)
        updateDisplays(stack, npc, refreshText = sourceChanged)
    }

    private fun stackFor(npc: NPC): Stack? {
        if (closed || !config.enabled) return null
        stacks[npc.id]?.takeIf { it.npcUuid == npc.uniqueId }?.let { return it }
        importPresentations(listOf(npc))
        return reconcile(npc)
    }

    private fun isPrimaryNpc(npc: NPC): Boolean =
        runCatching { npc.owningRegistry === CitizensAPI.getNPCRegistry() }.getOrDefault(false)

    private fun tickStacks() {
        if (closed || !config.enabled) return
        followSequence++
        stacks.values.toList().forEach { stack ->
            val npc = CitizensAPI.getNPCRegistry().getById(stack.npcId)
            if (npc == null || npc.uniqueId != stack.npcUuid) {
                removeStackOnly(stack.npcId)
                return@forEach
            }
            val bubbleExpired = stack.state.tick(config.followIntervalTicks.toInt())
            if (bubbleExpired) stack.bubbleBodyComponent = null
            updateDisplays(stack, npc, refreshText = bubbleExpired)
        }
    }

    private fun renderSource(stack: Stack) {
        val source = stack.state.source() ?: return
        stack.nameComponent = source.name
            ?.takeIf(String::isNotBlank)
            ?.let(::parseRaw)
            ?.colorIfAbsent(HEADER_COLOR)
            ?.let { label ->
                val ordinary = label.decorate(TextDecoration.BOLD)
                if (stack.npcUuid !in config.headingScaleByUuid) ordinary else {
                    // The navigation pack selects argument 2. A vanilla client keeps the readable name.
                    val heading = DialogHeading.H2.apply(label.decoration(TextDecoration.BOLD, false))
                    Component.translatable("arc.ui.compass.strip", "%s", ordinary, heading)
                }
            }
        stack.sourceBodyComponent = source.lines
            .takeIf { it.isNotEmpty() }
            ?.let { parsePermanentLines(it, stack.npcUuid in config.serviceLabelUuids) }
        if (!stack.state.bubbleActive()) stack.bubbleBodyComponent = null
    }

    private fun updateDisplays(stack: Stack, npc: NPC, refreshText: Boolean = false) {
        val name = stack.nameComponent
        val body = stack.bubbleBodyComponent ?: stack.sourceBodyComponent
        if (name == null && body == null) {
            removeDisplays(stack)
            return
        }
        val entity = npc.entity
        if (!npc.isSpawned || entity == null || !entity.isValid) {
            removeDisplays(stack)
            return
        }
        val source = stack.state.source() ?: return
        val offset = config.nameOffsetByUuid[stack.npcUuid] ?: config.nameOffset
        val customScale = config.scaleByUuid[stack.npcUuid]
        val scale = customScale?.toFloat() ?: config.scale
        val headingScale = config.headingScaleByUuid[stack.npcUuid]
        // TextDisplay uses 0.025 blocks per pixel. Leave one extra pixel above a full heading.
        val gap = maxOf(config.bodyGap, 0.275 * (customScale ?: 0.0),
            0.025 * (DialogHeading.H2.height + 1) * (headingScale ?: 0.0))
        val baseY = entity.y + (entity.height + offset)
        val serviceLabel = stack.npcUuid in config.serviceLabelUuids
        val nameAbove = serviceLabel && stack.bubbleBodyComponent == null && name != null && body != null
        // TextDisplay grows upward. Reserve every permanent row below the name, including during a content patch.
        val nameY = if (nameAbove) baseY + maxOf(gap, source.lineHeight.coerceIn(0.05, 2.0)) * source.lines.size else baseY
        val bodyY = if (nameAbove || name == null || body == null) baseY else
            baseY + npcHologramBodyOffset(gap, source.lineHeight, stack.state.visibleLines().size)
        val viewRange = npcHologramViewRange(source.viewRange, config.viewRange)
        // When speech replaces a prompt, the two layers must not interpolate through one another.
        val snap = serviceLabel && refreshText
        updateLayer(stack.name, entity, nameY, name, 0, viewRange, headingScale?.toFloat() ?: scale, refreshText, snap)
        updateLayer(stack.body, entity, bodyY, body, config.backgroundAlpha, viewRange, scale, refreshText, snap)
    }

    private fun updateLayer(
        layer: Layer,
        entity: Entity,
        targetY: Double,
        component: Component?,
        backgroundAlpha: Int,
        viewRange: Float,
        scale: Float,
        refreshText: Boolean,
        snap: Boolean,
    ) {
        if (component == null) {
            removeLayer(layer)
            return
        }
        val current = layer.display
        val rejected = layer.rejected
        val valid = current != null && current.isValid
        if (valid && current.world == entity.world) {
            // A display can become valid after spawn. Check this even during a retry delay.
            if (rejected != null) {
                layer.rejected = null
                activeLayers++
            }
            if (refreshText) {
                current.text(component)
                current.viewRange = viewRange
            }
            follow(current, entity, targetY, snap)
            return
        }

        val location = entity.location.apply { y = targetY }
        val repeated = !valid && !refreshText && rejected != null && rejected.world == location.world &&
            rejected.chunkX == location.blockX shr 4 && rejected.chunkZ == location.blockZ shr 4
        if (repeated && followSequence < rejected.retryAt) return
        if (current != null && !valid && rejected == null) invalidatedLayers++
        removeLayer(layer)
        val display = spawnDisplay(location, component, layer.tag, backgroundAlpha, viewRange, scale)
        createdLayers++
        layer.display = display
        if (display.isValid) {
            activeLayers++
            follow(display, entity, targetY)
        } else {
            rejectedSpawns++
            // Only consecutive immediate failures may skip one follow, at most four ticks between tries.
            val delay = if (repeated && config.followIntervalTicks <= 2L) 2L else 0L
            layer.rejected = RejectedSpawn(
                requireNotNull(location.world), location.blockX shr 4, location.blockZ shr 4, followSequence + delay,
            )
        }
    }

    private fun spawnDisplay(
        location: Location,
        component: Component,
        tag: String,
        backgroundAlpha: Int,
        viewRange: Float,
        scale: Float,
    ): TextDisplay =
        requireNotNull(location.world).spawn(location, TextDisplay::class.java) {
            it.text(component)
            it.isPersistent = false
            it.setGravity(false)
            it.isInvulnerable = true
            it.isVisibleByDefault = true
            it.brightness = Display.Brightness(15, 15)
            it.viewRange = viewRange
            it.billboard = Display.Billboard.CENTER
            it.isSeeThrough = false
            it.isShadowed = true
            it.backgroundColor = Color.fromARGB(backgroundAlpha, 15, 23, 30)
            it.lineWidth = config.lineWidth
            it.interpolationDuration = config.teleportDurationTicks
            it.teleportDuration = config.teleportDurationTicks
            it.transformation = Transformation(Vector3f(), AxisAngle4f(), Vector3f(scale), AxisAngle4f())
            it.addScoreboardTag(DISPLAY_TAG)
            it.addScoreboardTag(tag)
        }

    private fun follow(display: TextDisplay, entity: Entity, targetY: Double, snap: Boolean = false) {
        // Materialize a Location (including the NPC's yaw and pitch) only for an actual move.
        val dx = display.x - entity.x
        val dy = display.y - targetY
        val dz = display.z - entity.z
        val distanceSquared = dx * dx + dy * dy + dz * dz
        if (distanceSquared <= 0.0001) return
        display.teleportDuration = if (snap || distanceSquared > 64.0) 0 else config.teleportDurationTicks
        display.teleport(entity.location.apply { y = targetY })
    }

    private fun hasUnsupportedRenderer(trait: HologramTrait): Boolean {
        val renderers = buildList {
            addAll(trait.hologramRenderers)
            trait.nameRenderer?.let(::add)
        }
        return renderers.any { !it.javaClass.name.startsWith("net.citizensnpcs.trait.HologramTrait\$TextDisplay") }
    }

    private fun bridgeSpeech(npc: NPC, text: Text) {
        speechBridges += npc.id
        if (text.useSpeechBubbles()) text.toggleSpeechBubbles()
        if (!text.sendTextToChat()) text.toggleSendTextToChat()
    }

    private fun unbridgeSpeech(npc: NPC, text: Text?, desiredSendTextToChat: Boolean?) {
        speechBridges.remove(npc.id)
        if (text != null && desiredSendTextToChat != null && text.sendTextToChat() != desiredSendTextToChat) {
            text.toggleSendTextToChat()
        }
    }

    private fun clearStacks() {
        stacks.values.forEach(::removeDisplays)
        stacks.clear()
        speechBridges.clear()
    }

    private fun removeDisplays(stack: Stack) {
        removeLayer(stack.name)
        removeLayer(stack.body)
    }

    private fun resetRejectedLayer(layer: Layer) {
        if (layer.rejected != null && layer.display?.isValid != true) removeLayer(layer)
    }

    private fun removeLayer(layer: Layer) {
        val display = layer.display ?: return
        if (layer.rejected == null) activeLayers--
        layer.display = null
        layer.rejected = null
        display.remove()
    }

    private fun removeStackOnly(id: Int, forgetNameHides: Boolean = true) {
        stacks.remove(id)?.let { stack ->
            if (forgetNameHides) temporaryNameHideOwners.remove(stack.npcUuid)
            removeDisplays(stack)
        }
        speechBridges.remove(id)
    }

    private fun removeAbandonedDisplays() {
        var removed = 0
        Bukkit.getWorlds().forEach { world ->
            world.getEntitiesByClass(TextDisplay::class.java)
                .filter { DISPLAY_TAG in it.scoreboardTags }
                .forEach { display -> display.remove(); removed++ }
        }
        if (removed > 0) info("ARC_NPC_HOLOGRAM phase=ABANDONED_REMOVED count={}", removed)
    }

    private fun nativeNameplateValue(npc: NPC): String =
        npc.data().get<Any>(NPC.Metadata.NAMEPLATE_VISIBLE, true).toString().lowercase()

    private fun hideNativeNameplate(npc: NPC) {
        if (nativeNameplateValue(npc) == "false") return
        npc.data().setPersistent(NPC.Metadata.NAMEPLATE_VISIBLE, false)
        npc.scheduleUpdate(NPCUpdate.PACKET)
    }

    private fun parsePermanentLines(lines: List<String>, serviceLabel: Boolean): Component =
        lines.mapIndexed { index, raw ->
            val line = parseRaw(raw)
            val rendered = if (serviceLabel && !ControlIcons.hasRawMouseHint(line)) ControlIcons.render(line)
                else ControlIcons.bindMouseHint(line)
            rendered.colorIfAbsent(if (index == 0) LABEL_COLOR else VALUE_COLOR)
        }.joinLines()

    private fun List<Component>.joinLines(): Component =
        foldIndexed(Component.empty()) { index, result, line ->
            if (index == 0) result.append(line) else result.append(Component.newline()).append(line)
        }

    private fun parseRaw(raw: String): Component = when {
        raw.contains('&') || raw.contains('§') -> legacy.deserialize(raw.replace('§', '&'))
        raw.contains('<') -> runCatching { miniMessage.deserialize(raw) }.getOrElse { Component.text(raw) }
        else -> Component.text(raw)
    }

    private fun warnOnce(key: String, message: String, vararg args: Any?) {
        if (warned.add(key)) warn(message, *args)
    }
}

internal fun npcSpeechComponent(lines: List<Component>, fallbackColor: TextColor): Component =
    lines.map { it.colorIfAbsent(fallbackColor) }
        .foldIndexed(Component.empty()) { index, result, line ->
            if (index == 0) result.append(line) else result.append(Component.newline()).append(line)
        }
