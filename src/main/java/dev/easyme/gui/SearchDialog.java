package dev.easyme.gui;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Builds and displays Paper 26.3's native confirmation Dialog for ME Terminal search input.
 */
public final class SearchDialog {
    private SearchDialog() {
    }

    public static void show(
            Plugin plugin,
            Player player,
            String initialQuery,
            Consumer<String> onConfirm,
            Runnable onCancel
    ) {
        ClickCallback.Options callbackOptions = ClickCallback.Options.builder()
                .uses(1)
                .lifetime(Duration.ofMinutes(5))
                .build();

        ActionButton confirmButton = ActionButton.builder(Component.text("Search", NamedTextColor.GREEN))
                .width(120)
                .action(DialogAction.customClick((responseView, audience) -> {
                    String raw = responseView.getText("query");
                    String trimmed = raw == null ? "" : raw.trim();
                    String normalized = trimmed.isEmpty() ? null : trimmed.toLowerCase(Locale.ROOT);
                    Bukkit.getScheduler().runTask(plugin, () -> onConfirm.accept(normalized));
                }, callbackOptions))
                .build();

        ActionButton cancelButton = ActionButton.builder(Component.text("Cancel", NamedTextColor.RED))
                .width(120)
                .action(DialogAction.customClick((responseView, audience) ->
                        Bukkit.getScheduler().runTask(plugin, onCancel), callbackOptions))
                .build();

        Dialog dialog = Dialog.create(factory -> factory.empty()
                .base(DialogBase.builder(Component.text("ME Terminal Search", NamedTextColor.AQUA))
                        .body(List.of(DialogBody.plainMessage(
                                Component.text("Multi-word AND matching. Prefixes: #enchant  $lore  @material", NamedTextColor.GRAY))))
                        .inputs(List.of(
                                DialogInput.text("query", Component.text("Search Query"))
                                        .initial(initialQuery != null ? initialQuery : "")
                                        .maxLength(128)
                                        .width(260)
                                        .build()
                        ))
                        .canCloseWithEscape(true)
                        .pause(false)
                        .afterAction(DialogBase.DialogAfterAction.CLOSE)
                        .build())
                .type(DialogType.confirmation(confirmButton, cancelButton)));

        player.showDialog(dialog);
    }
}
