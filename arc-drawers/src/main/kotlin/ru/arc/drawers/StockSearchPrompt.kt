package ru.arc.drawers

import io.papermc.paper.dialog.Dialog
import io.papermc.paper.registry.data.dialog.ActionButton
import io.papermc.paper.registry.data.dialog.DialogBase
import io.papermc.paper.registry.data.dialog.action.DialogAction
import io.papermc.paper.registry.data.dialog.input.DialogInput
import io.papermc.paper.registry.data.dialog.type.DialogType
import net.kyori.adventure.text.event.ClickCallback
import org.bukkit.entity.Player
import java.lang.ref.WeakReference
import java.time.Duration

internal fun showStockSearch(player: Player, initial: String, onSubmit: (String) -> Unit) {
    val response = StockSearchResponse(player, onSubmit)
    val options = ClickCallback.Options.builder().uses(1).lifetime(Duration.ofSeconds(60)).build()
    fun button(key: String, width: Int, submit: Boolean): ActionButton {
        val action = DialogAction.customClick({ fields, audience ->
            if (audience is Player) response.finish(audience, if (submit) fields.getText("query") else null)
        }, options)
        return ActionButton.builder(DrawerText.message(key)).width(width).action(action).build()
    }

    val query = DialogInput.text("query", DrawerText.message("stock.search.label"))
        .width(300).maxLength(48).initial(initial).build()
    val base = DialogBase.builder(DrawerText.message("stock.search.title"))
        .inputs(listOf(query)).canCloseWithEscape(true).pause(false)
        .afterAction(DialogBase.DialogAfterAction.CLOSE).build()
    // CLOSE restores the client's previous screen. Reopening the inventory would replace its session.
    player.showDialog(Dialog.create { factory ->
        factory.empty().base(base).type(DialogType.multiAction(
            listOf(button("stock.search.submit", 300, submit = true)),
            button("stock.search.cancel", 200, submit = false),
            1,
        ))
    })
}

internal class StockSearchResponse(player: Player, private var onSubmit: ((String) -> Unit)?) {
    private val owner = player.uniqueId
    private val view = WeakReference(player.openInventory)

    fun finish(player: Player, query: String?) {
        if (player.uniqueId != owner || !player.isOnline || view.get() !== player.openInventory) return
        val submit = onSubmit ?: return
        onSubmit = null
        if (query != null) submit(query)
    }
}
