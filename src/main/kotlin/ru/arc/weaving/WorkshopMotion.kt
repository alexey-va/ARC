package ru.arc.weaving

/** Physical state shared by the display renderer and the player controls. */
internal data class WorkshopPose(
    val progress: Int = 0,
    val shuttle: Double = 0.0,
    val beat: Float = 0f,
    val pedal: Float = 0f,
    val pins: Int = 0,
    val holes: Int = 0,
    val motif: Int = 0, // Four punched positions per completed row, bottom first.
    val wheel: Float = 0f,
    val feed: Float = 0f,
    val clamp: Float = 0f,
    val drop: Float = 0f,
    val assembly: AssemblyPlan? = null,
    val fitted: Int = 0,
    val slide: Float = 0f,
    val gauge: JointGauge? = null,
)

/** Centers in LoomDisplayModel space. The bottom pegs sit just in front of the opaque IA anchor. */
internal object WorkshopParts {
    fun pins(i: Int) = if (i % 2 == 0) WorkshopTarget((i / 2 - 1) * .24, .737, .51, .275, 0)
        else WorkshopTarget((i / 2 - 1) * .24, 1.396, -.0715, .28, 0)
    val beam = WorkshopTarget(0.0, .737, .51, .45, 0)
    fun shuttle(side: Int) = WorkshopTarget(side * .93, 1.425, .326, .52, 0)
    val reed = WorkshopTarget(0.0, 1.33, .305, .52, 0)
    fun treadle(side: Int) = WorkshopTarget(side * .99, .255, .37, .49, 0)
    val cord = WorkshopTarget(1.418, 1.67, .337, .55, 0)
    fun card(bit: Int) = WorkshopTarget(-2.79 + if (bit % 2 == 0) -.22 else .22,
        1.55 + if (bit < 2) .205 else -.205, .345, .37, 0)
    val flywheel = WorkshopTarget(2.79, 1.55, .29, .89, 0)
    val vise = WorkshopTarget(-.939, .755, .44, .53, 0)
    val plane = WorkshopTarget(-.70, 1.56, -.335, .59, 0)
    fun handle(side: Int) = WorkshopTarget(.816 * side, 2.89, -.51, .54, 0)
}

/** The next operation is enabled only once the previous part has come to rest. */
internal class WorkshopMotion(
    val type: LoomType, started: Int, random: kotlin.random.Random = kotlin.random.Random.Default,
    assemblyId: String? = null,
) {
    private val assembly = if (type == LoomType.ASSEMBLY) AssemblyPlan(assemblyId) else null

    enum class Sound { THREAD, SHUTTLE, BEAT, PEDAL, PUNCH, TURN, CLAMP, SLIP, PLANE, PRESS }
    private class Stroke(
        val part: WorkshopTarget, val hint: String, val sound: Sound, val ticks: Int,
        val render: (Float) -> WorkshopPose,
    )

    private val strokes = buildList {
        var woven = 0
        with(WorkshopParts) {
            when (type) {
                LoomType.TABLE -> {
                    for (i in 0 until type.goal) {
                        val hint = if (i == 0) "Закрепи нить на нижнем штырьке"
                            else if (i % 2 == 1) "Протяни нить наверх" else "Подхвати нить внизу"
                        add(Stroke(pins(i), hint, Sound.THREAD, 4) {
                            WorkshopPose(pins = i + 1)
                        })
                    }
                    add(Stroke(beam, "Смотай ткань на нижний вал", Sound.TURN, 16) { t ->
                        WorkshopPose(progress = (type.goal * t).toInt(), pins = type.goal, wheel = t * TAU)
                    })
                }
                LoomType.HOME -> for (row in 0 until type.goal) {
                    val left = row % 2 == 0
                    add(Stroke(shuttle(if (left) -1 else 1), if (left) "Пусти челнок вправо" else "Верни челнок влево",
                        Sound.SHUTTLE, 12) { t ->
                        WorkshopPose(progress = row, shuttle = if (left) t.toDouble() else 1.0 - t)
                    })
                    add(Stroke(reed, "Прибей нить планкой по центру", Sound.BEAT, 12) { t ->
                        WorkshopPose(progress = if (t >= .5f) row + 1 else row, shuttle = if (left) 1.0 else 0.0,
                            beat = pulse(t))
                    })
                }
                LoomType.BROAD -> for (row in 0 until type.goal) {
                    val side = if (row % 2 == 0) -1 else 1
                    val from = if (side == -1) 0.0 else 1.0
                    add(Stroke(treadle(side), if (side == -1) "Нажми левую педаль" else "Нажми правую педаль",
                        Sound.PEDAL, 6) { t -> WorkshopPose(progress = row, pedal = side * t, shuttle = from) })
                    add(Stroke(cord, "Потяни за шнур справа", Sound.SHUTTLE, 16) { t ->
                        val pass = ((t - .12f) / .70f).coerceIn(0f, 1f)
                        WorkshopPose(progress = if (pass == 1f) row + 1 else row,
                            pedal = side * ((1f - t) * 4f).coerceAtMost(1f), beat = pulse(t),
                            shuttle = if (side == -1) pass.toDouble() else 1.0 - pass)
                    })
                }
                LoomType.JACQUARD -> for (row in 0 until type.goal) {
                    val previousRows = woven
                    val holes = (0..3).shuffled(random).take(if (row == 1) 3 else 2).sorted()
                    var mask = 0
                    for (bit in holes) {
                        mask = mask or (1 shl bit)
                        val punched = mask
                        add(Stroke(card(bit), "Пробей метку на карте слева", Sound.PUNCH, 6) { t ->
                            WorkshopPose(progress = row, holes = punched, motif = previousRows, wheel = row * QUARTER, beat = pulse(t),
                                shuttle = if (row % 2 == 0) 0.0 else 1.0)
                        })
                    }
                    val completedRows = previousRows or (mask shl (4 * row))
                    woven = completedRows
                    add(Stroke(flywheel, "Поверни колесо справа", Sound.TURN, 20) { t ->
                        WorkshopPose(progress = if (t == 1f) row + 1 else row,
                            motif = if (t == 1f) completedRows else previousRows,
                            holes = if (t == 1f) 0 else mask, wheel = (row + t) * QUARTER,
                            shuttle = if (row % 2 == 0) t.toDouble() else 1.0 - t, beat = pulse(t))
                    })
                }
                LoomType.CARPENTER -> {
                    add(Stroke(vise, "Зажми доску в тисках слева", Sound.CLAMP, 10) { t ->
                        WorkshopPose(feed = -t, clamp = t)
                    })
                    for (pass in 0 until type.goal) {
                        add(Stroke(plane, "Возьми рубанок слева", Sound.PLANE, 10) { t ->
                            WorkshopPose(progress = pass + 1, clamp = 1f, feed = 1f - 2f * t)
                        })
                    }
                    add(Stroke(vise, "Разожми тиски", Sound.CLAMP, 10) { t ->
                        WorkshopPose(progress = type.goal, clamp = 1f - t, feed = t - 1f)
                    })
                }
                LoomType.ASSEMBLY -> {
                    val plan = checkNotNull(assembly)
                    for ((i, step) in plan.steps.withIndex()) {
                        add(Stroke(step.target, step.hint, Sound.PUNCH, 8) { t ->
                            if (t == 1f) WorkshopPose(assembly = plan, fitted = i + 1)
                            else WorkshopPose(assembly = plan, fitted = i, slide = t)
                        })
                        val fitted = i + 1
                        val final = fitted == plan.steps.size
                        if (final || (plan.steps.size >= 4 && fitted == plan.steps.size / 2)) {
                            add(Stroke(AssemblyBench.lock, "Метка в скобках → нажми зажим справа", Sound.CLAMP, 12) { t ->
                                WorkshopPose(assembly = plan, fitted = fitted, clamp = if (final) t else pulse(t),
                                    progress = if (final && t == 1f) 1 else 0)
                            })
                        }
                    }
                }
                LoomType.PRESS -> for (i in 0 until 8) {
                    val down = i < 4
                    val side = if (i % 2 == 0) 1 else -1
                    val hint = if (down) "Опусти плиту за рукоять" else "Поверни обратно и подними плиту"
                    add(Stroke(handle(side), hint, Sound.PRESS, if (i == 3) 24 else 14) { t ->
                        val phase = if (i == 3) (t * 1.75f).coerceAtMost(1f) else t
                        val turns = if (down) i + phase else 8f - i - phase
                        WorkshopPose(progress = if (i == 7 && t == 1f) 2 else if (!down || turns == 4f) 1 else 0,
                            wheel = turns * HALF, drop = turns / 4f)
                    })
                }
            }
        }
    }

    private var index = 0
    private var serial = 0
    private var lastAction = started
    private var movingSince: Int? = null
    private var planing = false
    private var gaugeSince = started
    private var lastAligned: Int? = null
    private var contact: WorkshopTarget? = null
    private val stroke get() = strokes.getOrNull(index)
    var pose = WorkshopPose(assembly = assembly)
        private set
    val finished get() = index == strokes.size
    val target: WorkshopTarget? get() {
        if (movingSince != null || planing || pose.gauge?.slipped == true) return null
        contact?.takeIf { it.step == serial }?.let { return it }
        return stroke?.part?.frontContact(type, pose)?.copy(step = serial)?.also { contact = it }
    }
    val hint get() = when {
        finished -> "Готово"
        pose.gauge?.slipped == true -> "Мимо · повтори зажим, детали на месте"
        planing -> "Веди прицел вправо вдоль доски"
        movingSince != null -> ""
        else -> stroke!!.hint
    }
    val count get() = "${minOf(index + 1, strokes.size)}/${strokes.size}"
    val followPlane get() = planing
    fun expired(now: Int) = now - lastAction >= 20 * 90

    fun touch(part: WorkshopTarget, now: Int): Sound? {
        val current = stroke ?: return null
        if (expired(now) || part != target) return null
        lastAction = now
        serial++
        if (pose.gauge != null) {
            // Acknowledge the last frame actually shown, allowing for one interpolated move and network delay.
            val aligned = lastAligned
            lastAligned = null
            if (aligned == null || now - aligned !in 0..4) {
                pose = pose.copy(gauge = pose.gauge?.copy(slipped = true))
                return Sound.SLIP
            }
        }
        if (current.sound == Sound.PLANE) planing = true else movingSince = now
        return current.sound
    }

    /** The plane follows the crosshair along the workpiece. A pause keeps the cut in place. */
    fun tick(now: Int, aimX: Double? = null) {
        val current = stroke ?: return
        if (expired(now)) return
        if (planing) {
            if (aimX == null || !aimX.isFinite() || aimX !in -1.5..1.5) return
            val wanted = (aimX / .65).toFloat().coerceIn(-1f, 1f)
            if (wanted <= pose.feed) return
            pose = pose.copy(feed = minOf(wanted, pose.feed + .28f))
            lastAction = now
            if (pose.feed < 1f) return
            planing = false
            movingSince = now
        }
        val start = movingSince
        if (start == null) {
            if (pose.gauge != null) {
                if (pose.gauge?.slipped == true) {
                    if (now - lastAction < JointGauge.RETRY_TICKS) return
                    gaugeSince = now
                }
                updateGauge(now)
            }
            // The treadle springs back if the shuttle is not released while the shed is open.
            if (type == LoomType.BROAD && current.sound == Sound.SHUTTLE && now - lastAction >= 100) {
                index--
                serial++
                pose = pose.copy(pedal = 0f)
            }
            return
        }
        val t = ((now - start).toFloat() / current.ticks).coerceIn(0f, 1f)
        pose = current.render(t * t * (3f - 2f * t))
        if (t == 1f) {
            movingSince = null
            index++
            if (assembly != null && stroke?.sound == Sound.CLAMP) {
                gaugeSince = now
                updateGauge(now)
            }
        }
    }

    private fun updateGauge(now: Int) {
        val gauge = JointGauge.sample(now - gaugeSince, pose.fitted, checkNotNull(assembly).steps.size)
        if (gauge.aligned) lastAligned = now
        pose = pose.copy(gauge = gauge)
    }

    companion object {
        private const val HALF = kotlin.math.PI.toFloat()
        private const val QUARTER = HALF * .5f
        private const val TAU = HALF * 2f
        private fun pulse(t: Float) = 1f - kotlin.math.abs(2f * t - 1f)
    }
}
