package io.github.nareekminecraft9.basehunter;

import io.github.nareekminecraft9.basehunter.modules.*;

import meteordevelopment.meteorclient.addons.MeteorAddon;
import meteordevelopment.meteorclient.systems.modules.Category;
import meteordevelopment.meteorclient.systems.modules.Modules;

import net.minecraft.item.Items;

public class BaseHunterAddon extends MeteorAddon {
    public static final Category CATEGORY =
        new Category("BaseHunter", Items.COMPASS.getDefaultStack());

    @Override
    public void onRegisterCategories() {
        Modules.registerCategory(CATEGORY);
    }

    @Override
    public void onInitialize() {
        Modules modules = Modules.get();

        modules.add(new AimAssist());
        modules.add(new AmethystESP());
        modules.add(new AnchorAuraPlus());
        modules.add(new BaseChunkFinder());
        modules.add(new CrystalAuraPlus());
        modules.add(new MaceCombo());
        modules.add(new ShieldBreaker());
        modules.add(new SoundESP());
        modules.add(new SprintPlus());
        modules.add(new StepPlus());
        modules.add(new WindMace());
        modules.add(new ElytraMaceAuto());
        Modules.get().add(new KillAuraPlus());
        Modules.get().add(new SurroundPlus());
        Modules.get().add(new AutoTotemPlus());
        Modules.get().add(new HoleFillPlus());
        Modules.get().add(new AutoDig());
        Modules.get().add(new PlayerTraffic());
        Modules.get().add(new BuriedTreasureFinder());
        Modules.get().add(new ScaffoldPlus());
        Modules.get().add(new AutoDodge());
        Modules.get().add(new TrapPlus());
        Modules.get().add(new AutoPearl());
        Modules.get().add(new CombatCoordinator());
        Modules.get().add(new HitCrystalModule());
        Modules.get().add(new WTap());
        Modules.get().add(new DeepslateOrientationESP());
        modules.add(new LeverDispenserAlert());
        modules.add(new SpawnerFinder());
        modules.add(new EntityFinder());
        modules.add(new HiddenLightFinder());
        modules.add(new ScreenDump());
        modules.add(new CombatArbitrator.java());
        modules.add(new DamageCalculator.java());
        
    }

    @Override
    public String getPackage() {
        return "io.github.nareekminecraft9.basehunter";
    }
}
