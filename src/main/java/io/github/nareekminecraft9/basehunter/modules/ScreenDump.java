package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.misc.Keybind;
import meteordevelopment.meteorclient.utils.player.ChatUtils;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.LoreComponent;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.screen.slot.Slot;
import net.minecraft.text.Text;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 開いているメニュー画面(チェスト型の画面など)の中身を、ファイルに書き出す。
 * アイテムの名前・個数・説明文(価格などが書かれている行)を、そのまま記録する。
 * 自動操作はしない。画面の作りを調べるためだけのもの。
 */
public class ScreenDump extends Module {
    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Keybind> dumpKey = sg.add(new KeybindSetting.Builder()
        .name("dump-key")
        .description("メニュー画面を開いた状態で、このキーを押すと、中身をファイルに書き出す。")
        .defaultValue(Keybind.none()).build());

    private final Setting<Boolean> skipEmpty = sg.add(new BoolSetting.Builder()
        .name("skip-empty-slots").description("空のスロットは、書き出さない。")
        .defaultValue(true).build());

    private boolean wasPressed = false;

    public ScreenDump() {
        super(BaseHunterAddon.CATEGORY, "screen-dump",
            "開いているメニュー画面の中身(名前・説明文)を、ファイルに書き出す。");
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null) return;

        // 押した瞬間だけ書き出す
        boolean pressed = dumpKey.get().isPressed();
        boolean justPressed = pressed && !wasPressed;
        wasPressed = pressed;
        if (!justPressed) return;

        if (!(mc.currentScreen instanceof HandledScreen<?> screen)) {
            ChatUtils.warning("ScreenDump: メニュー画面(チェスト型の画面など)を開いてから、押してください");
            return;
        }

        StringBuilder sb = new StringBuilder();
        sb.append("画面のタイトル: ").append(screen.getTitle().getString()).append('\n');
        sb.append("画面の種類: ").append(screen.getScreenHandler().getClass().getSimpleName()).append('\n');
        sb.append("スロット数: ").append(screen.getScreenHandler().slots.size()).append("\n\n");

        int written = 0;
        for (Slot slot : screen.getScreenHandler().slots) {
            ItemStack stack = slot.getStack();
            if (stack.isEmpty() && skipEmpty.get()) continue;

            // 自分のインベントリ側は、書き出さない(メニュー側だけ)
            if (slot.inventory == mc.player.getInventory()) continue;

            sb.append("[スロット ").append(slot.id).append("] ")
                .append(Registries.ITEM.getId(stack.getItem()))
                .append(" x").append(stack.getCount()).append('\n');
            sb.append("  名前: ").append(stack.getName().getString()).append('\n');

            LoreComponent lore = stack.get(DataComponentTypes.LORE);
            if (lore != null) {
                for (Text line : lore.lines()) {
                    sb.append("  説明: ").append(line.getString()).append('\n');
                }
            }
            sb.append('\n');
            written++;
        }

        Path file = mc.runDirectory.toPath().resolve("basehunter-screen-dump.txt");
        try {
            Files.writeString(file, sb.toString(), StandardCharsets.UTF_8);
            ChatUtils.info("ScreenDump: %d個のアイテムを書き出しました -> %s", written, file.toString());
        } catch (IOException e) {
            ChatUtils.error("ScreenDump: 書き出しに失敗しました (%s)", e.getMessage());
        }
    }
}
