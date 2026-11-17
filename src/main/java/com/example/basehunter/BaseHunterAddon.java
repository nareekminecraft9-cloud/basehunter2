
package com.example.basehunter;

import com.example.basehunter.modules.ScaffoldPlus;
import com.example.basehunter.modules.StepPlus;
import com.example.basehunter.modules.SprintPlus;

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

        modules.add(new ScaffoldPlus());
        modules.add(new StepPlus());
        modules.add(new SprintPlus());
    }

    @Override
    public String getPackage() {
        return "com.example.basehunter";
    }
}
