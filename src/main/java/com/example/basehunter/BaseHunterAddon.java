
package com.example.basehunter;

import com.example.basehunter.modules.ScaffoldPlus;
import com.example.basehunter.modules.StepPlus;
import com.example.basehunter.modules.SprintPlus;

import meteordevelopment.meteorclient.addons.MeteorAddon;
import meteordevelopment.meteorclient.systems.modules.Category;
import meteordevelopment.meteorclient.systems.modules.Modules;

public class BaseHunterAddon extends MeteorAddon {
    public static final Category CATEGORY = new Category("BaseHunter");

    @Override
    public void onInitialize() {
        // カテゴリーを先に登録する
        Modules.registerCategory(CATEGORY);

        // モジュールを登録する
        Modules.get().add(new ScaffoldPlus());
        Modules.get().add(new StepPlus());
        Modules.get().add(new SprintPlus());
    }

    @Override
    public String getPackage() {
        return "com.example.basehunter";
    }
}
