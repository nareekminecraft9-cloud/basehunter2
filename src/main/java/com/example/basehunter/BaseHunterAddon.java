
package com.example.basehunter;

import com.example.basehunter.modules.CrystalAuraPlus;
import com.example.basehunter.modules.ScaffoldPlus;
import com.example.basehunter.modules.StepPlus;
import com.example.basehunter.modules.SprintPlus;

import meteordevelopment.meteorclient.addons.MeteorAddon;
import meteordevelopment.meteorclient.systems.modules.Category;
import meteordevelopment.meteorclient.systems.modules.Modules;

import net.minecraft.item.Items;
import net.minecraft.item.ItemStack;

public class BaseHunterAddon extends MeteorAddon {
    public static final Category CATEGORY =
        new Category("BaseHunter", new ItemStack(Items.DIAMOND));

    @Override
    public void onInitialize() {
        Modules.get().add(new CrystalAuraPlus());
        Modules.get().add(new ScaffoldPlus());
        Modules.get().add(new StepPlus());
        Modules.get().add(new SprintPlus());

        System.out.println("BaseHunter initialized!");
    }

    @Override
    public String getPackage() {
        return "com.example.basehunter";
    }
}
