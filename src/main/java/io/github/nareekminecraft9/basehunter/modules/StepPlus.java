
package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.attribute.EntityAttributeInstance;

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

    private double originalHeight = 0.6;

    public StepPlus() {
        super(BaseHunterAddon.CATEGORY, "step-plus",
            "段差をジャンプせずに登れるようにする");
    }

    @Override
    public void onActivate() {
        if (mc.player == null) return;

        EntityAttributeInstance attribute =
            mc.player.getAttributeInstance(EntityAttributes.STEP_HEIGHT);

        if (attribute == null) return;

        originalHeight = attribute.getBaseValue();
        attribute.setBaseValue(height.get());
    }

    @Override
    public void onDeactivate() {
        if (mc.player == null) return;

        EntityAttributeInstance attribute =
            mc.player.getAttributeInstance(EntityAttributes.STEP_HEIGHT);

        if (attribute == null) return;

        attribute.setBaseValue(originalHeight);
    }
}
