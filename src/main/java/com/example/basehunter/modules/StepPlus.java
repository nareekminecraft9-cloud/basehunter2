package com.example.basehunter.modules;

import com.example.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;

public class StepPlus extends Module {
    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Double> height = sg.add(new DoubleSetting.Builder()
        .name("height")
        .description("ジャンプせずに、登れる、高さ。")
        .defaultValue(1.0).min(0.5).sliderMax(2.0).build());

    public StepPlus() {
        super(BaseHunterAddon.CATEGORY, "step-plus",
            "段差を、ジャンプせず、登れるようにする。");
    }

    @Override
    public void onActivate() {
        mc.player.setStepHeight(height.get().floatValue());
    }

    @Override
    public void onDeactivate() {
        mc.player.setStepHeight(0.6f); // バニラの、初期値に、戻す
    }
}
