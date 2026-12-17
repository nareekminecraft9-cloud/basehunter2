package io.github.nareekminecraft9.basehunter.modules;

import io.github.nareekminecraft9.basehunter.BaseHunterAddon;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.entity.Entity;
import net.minecraft.entity.decoration.EndCrystalEntity;
import net.minecraft.util.math.Vec3d;

import java.util.stream.StreamSupport;

public class AutoDodge extends Module {
    private final SettingGroup sg = settings.getDefaultGroup();

    private final Setting<Double> dangerRange = sg.add(new DoubleSetting.Builder()
        .name("danger-range")
        .description("この距離以内に、クリスタルが、現れたら、回避する。")
        .defaultValue(6.0).min(1).sliderMax(15).build());

    private final Setting<Boolean> jump = sg.add(new BoolSetting.Builder()
        .name("jump")
        .description("危険なとき、自動でジャンプする。")
        .defaultValue(true).build());

    private final Setting<Boolean> strafe = sg.add(new BoolSetting.Builder()
        .name("strafe")
        .description("危険なとき、横に動いて、位置をずらす。")
        .defaultValue(true).build());

    private int strafeDir = 1;

    public AutoDodge() {
        super(BaseHunterAddon.CATEGORY, "auto-dodge",
            "近くに、クリスタルが、現れたら、自動で、ジャンプ・横移動して、回避する。");
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.player == null || mc.world == null) return;

        boolean danger = StreamSupport.stream(mc.world.getEntities().spliterator(), false)
            .anyMatch(e -> e instanceof EndCrystalEntity
                && mc.player.distanceTo(e) <= dangerRange.get());

        if (!danger) return;

        if (jump.get() && mc.player.isOnGround()) {
            mc.player.jump();
        }

        if (strafe.get()) {
            strafeDir *= -1; // 毎回、向きを、切り替えて、予測しにくくする
            Vec3d look = mc.player.getRotationVector();
            double perpX = -look.z * strafeDir;
            double perpZ = look.x * strafeDir;
            mc.player.setVelocity(
                mc.player.getVelocity().x + perpX * 0.3,
                mc.player.getVelocity().y,
                mc.player.getVelocity().z + perpZ * 0.3
            );
        }
    }
}
