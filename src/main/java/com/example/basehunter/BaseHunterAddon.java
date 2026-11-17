package com.example.basehunter;

import com.example.basehunter.modules.*;
import com.mojang.logging.LogUtils;
import meteordevelopment.meteorclient.addons.MeteorAddon;
import meteordevelopment.meteorclient.systems.modules.Category;
import meteordevelopment.meteorclient.systems.modules.Modules;
import org.slf4j.Logger;

public class BaseHunterAddon extends MeteorAddon {
    public static final Logger LOG = LogUtils.getLogger();
    public static final Category CATEGORY = new Category("BaseHunter");

    @Override
    public void onInitialize() {
        LOG.info("BaseHunter addon loaded");
        Modules.get().add(new BaseChunkFinder());
        Modules.get().add(new AmethystESP());
        Modules.get().add(new SoundESP());
        Modules.get().add(new AimAssist());
        Modules.get().add(new MaceCombo());
        Modules.get().add(new ElytraMaceAuto());
        Modules.get().add(new WindMace());
        Modules.get().add(new ShieldBreaker());
    }

    @Override
    public void onRegisterCategories() {
        Modules.registerCategory(CATEGORY);
    }

    @Override
    public String getPackage() {
        return "com.example.basehunter";
        Modules.get().add(new ScaffoldPlus());
        Modules.get().add(new StepPlus());
        Modules.get().add(new SprintPlus());
        Modules.get().add((new CrystalAuraPlus.java));
        Modules.get().add(new AnchorAuraPlus.java());
    }
}
