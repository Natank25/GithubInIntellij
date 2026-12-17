package io.github.natank25.projects.board

import io.github.natank25.api.model.ProjectItem

/**
 * The project's own item order, which GitHub changes by putting an item after another (`afterId`; none: the top).
 * Cards and unsorted rows show it, so dropping an item under a card puts it after that card in the whole project,
 * whatever filtered-out items lie between. No Swing.
 */
object ProjectOrder {
    /** Where a drop puts the item: after [afterId], or at the top of the project when null. */
    data class Drop(val afterId: String?)

    /**
     * The drop of [itemId] at [index] (an insert position, 0 = above the first card) in [shown], the cards of the
     * column or rows as shown before the drop. Null when the item is in [shown] and would stay where it is.
     */
    fun drop(shown: List<ProjectItem>, itemId: String, index: Int): Drop? {
        val from = shown.indexOfFirst { it.id == itemId }
        val others = shown.filterNot { it.id == itemId }
        val at = (if (from in 0 until index) index - 1 else index).coerceIn(0, others.size)
        if (from >= 0 && at == from) return null
        return Drop(others.getOrNull(at - 1)?.id)
    }

    /** [items] with [itemId] moved after [afterId] (to the top when null); unchanged when either is missing. */
    fun moved(items: List<ProjectItem>, itemId: String, afterId: String?): List<ProjectItem> {
        val item = items.firstOrNull { it.id == itemId } ?: return items
        if (afterId == itemId) return items
        val rest = items.filterNot { it.id == itemId }
        val at = if (afterId == null) 0 else rest.indexOfFirst { it.id == afterId }.takeIf { it >= 0 }?.plus(1) ?: return items
        return rest.toMutableList().apply { add(at, item) }
    }

    /** The id of the item just above [itemId] in [items] (null: it is first), to put it back with [moved]. */
    fun above(items: List<ProjectItem>, itemId: String): String? =
        items.indexOfFirst { it.id == itemId }.takeIf { it > 0 }?.let { items[it - 1].id }
}
