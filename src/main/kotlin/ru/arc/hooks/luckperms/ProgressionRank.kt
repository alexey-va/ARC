package ru.arc.hooks.luckperms

import net.luckperms.api.node.Node
import net.luckperms.api.node.types.InheritanceNode

// Only direct, permanent ArcRanks progression counts. Staff, donor and temporary groups do not.
private val progression = listOf("peasant", "citizen", "artisan", "knight", "baron", "count", "prince", "caesar")
    .mapIndexed { index, name -> "rank_$name" to index + 1 }.toMap()

internal fun progressionRank(nodes: Collection<Node>): Int = nodes.asSequence()
    .filterIsInstance<InheritanceNode>()
    .filter { it.value && !it.hasExpiry() && it.contexts.isEmpty }
    .maxOfOrNull { progression[it.groupName] ?: 0 } ?: 0

internal fun hasMasterRank(nodes: Collection<Node>): Boolean =
    progressionRank(nodes) >= progression.getValue("rank_artisan")
