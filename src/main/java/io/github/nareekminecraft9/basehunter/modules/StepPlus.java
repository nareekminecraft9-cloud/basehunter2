package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.game.GameLeftEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.entity.attribute.EntityAttributeInstance;
import net.minecraft.entity.attribute.EntityAttributes;

public class StepPlus extends Module {
    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Double> height = sg.add(
        new DoubleSetting.Builder()
            .name("height")
            .description("ジャンプせずに登れる高さ")
            .defaultValue(1.0)
            .min(0.5)
            .sliderMax(2.0)
            .build()
    );

    /** 書き換える前の、元の値。まだ、書き換えていないときは null。 */
    private Double originalHeight = null;

    public StepPlus() {
        super(BaseHunterAddon.CATEGORY, "step-plus",
            "段差をジャンプせずに登れるようにする");
    }

    @Override
    public void onDeactivate() {
        if (mc.player == null) {
            originalHeight = null;
            return;
        }

        EntityAttributeInstance attribute = mc.player.getAttributeInstance(EntityAttributes.STEP_HEIGHT);
        if (attribute != null && originalHeight != null) {
            attribute.setBaseValue(originalHeight);
        }
        originalHeight = null;
    }

    // 再接続などで、プレイヤーが作り直されても、設定を変えても、毎tick、正しい値に、揃える
    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null) return;

        EntityAttributeInstance attribute = mc.player.getAttributeInstance(EntityAttributes.STEP_HEIGHT);
        if (attribute == null) return;

        if (originalHeight == null) {
            originalHeight = attribute.getBaseValue();
        }

        if (Math.abs(attribute.getBaseValue() - height.get()) > 1e-6) {
            attribute.setBaseValue(height.get());
        }
    }

    @EventHandler
    private void onGameLeft(GameLeftEvent event) {
        // 古いプレイヤーの値は、新しいプレイヤーには、当てはまらない
        originalHeight = null;
    }
}
