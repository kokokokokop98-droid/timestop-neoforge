package com.example.timestop;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@Mod(TimeStopMod.MOD_ID)
public class TimeStopMod {
    public static final String MOD_ID = "timestop";

    private static boolean timeStopped = false;
    private static UUID casterUuid = null;

    private static final Map<UUID, Vec3> frozenPositions = new HashMap<>();
    private static final Map<UUID, Vec3> frozenVelocities = new HashMap<>();
    private static final Map<UUID, Boolean> frozenMobAi = new HashMap<>();
    private static final Map<ResourceKey<Level>, Long> frozenDayTimes = new HashMap<>();

    public TimeStopMod() {
        NeoForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent
    public void onRightClickItem(PlayerInteractEvent.RightClickItem event) {
        if (event.getLevel().isClientSide()) return;
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        if (event.getHand() != InteractionHand.MAIN_HAND) return;
        if (!event.getItemStack().is(Items.CLOCK)) return;

        if (!timeStopped) {
            enableTimeStop(player);
        } else if (player.getUUID().equals(casterUuid)) {
            disableTimeStop(player.server);
        } else {
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.FAIL);
        }
    }

    @SubscribeEvent
    public void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (event.getLevel().isClientSide()) return;
        if (!(event.getEntity() instanceof ServerPlayer player)) return;

        if (timeStopped && !player.getUUID().equals(casterUuid)) {
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.FAIL);
        }
    }

    @SubscribeEvent
    public void onRightClickEntity(PlayerInteractEvent.EntityInteract event) {
        if (event.getLevel().isClientSide()) return;
        if (!(event.getEntity() instanceof ServerPlayer player)) return;

        if (timeStopped && !player.getUUID().equals(casterUuid)) {
            event.setCanceled(true);
            event.setCancellationResult(InteractionResult.FAIL);
        }
    }

    @SubscribeEvent
    public void onServerTick(ServerTickEvent.Post event) {
        if (!timeStopped) return;

        for (ServerLevel level : event.getServer().getAllLevels()) {
            long savedDayTime = frozenDayTimes.computeIfAbsent(level.dimension(), k -> level.getDayTime());
            level.setDayTime(savedDayTime);

            for (Entity entity : level.getAllEntities()) {
                if (entity.getUUID().equals(casterUuid)) continue;

                Vec3 pos = frozenPositions.computeIfAbsent(entity.getUUID(), id -> entity.position());
                frozenVelocities.putIfAbsent(entity.getUUID(), entity.getDeltaMovement());

                entity.setDeltaMovement(Vec3.ZERO);
                entity.fallDistance = 0.0F;
                entity.hurtMarked = true;

                if (entity instanceof ServerPlayer targetPlayer) {
                    if (targetPlayer.position().distanceToSqr(pos) > 0.0001) {
                        targetPlayer.teleportTo(level, pos.x, pos.y, pos.z, targetPlayer.getYRot(), targetPlayer.getXRot());
                    }
                    targetPlayer.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 10, 255, false, false));
                } else {
                    if (entity.position().distanceToSqr(pos) > 0.0001) {
                        entity.setPos(pos.x, pos.y, pos.z);
                    }
                    if (entity instanceof Mob mob) {
                        frozenMobAi.putIfAbsent(mob.getUUID(), mob.isNoAi());
                        mob.getNavigation().stop();
                        mob.setNoAi(true);
                    }
                    if (entity instanceof LivingEntity living) {
                        living.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 10, 255, false, false));
                    }
                }
            }
        }
    }

    @SubscribeEvent
    public void onLivingIncomingDamage(LivingIncomingDamageEvent event) {
        if (!timeStopped) return;
        Entity attacker = event.getSource().getEntity();
        if (attacker != null && !attacker.getUUID().equals(casterUuid)) {
            event.setCanceled(true);
        }
    }

    // Если владелец часов вышел, время не должно остаться остановленным
    @SubscribeEvent
    public void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (timeStopped && event.getEntity() instanceof ServerPlayer player
                && player.getUUID().equals(casterUuid)) {
            disableTimeStop(player.server);
        }
    }

    // Возвращаем мобам ИИ до сохранения мира
    @SubscribeEvent
    public void onServerStopping(ServerStoppingEvent event) {
        if (timeStopped) {
            disableTimeStop(event.getServer());
        }
    }

    private void enableTimeStop(ServerPlayer caster) {
        timeStopped = true;
        casterUuid = caster.getUUID();

        frozenPositions.clear();
        frozenVelocities.clear();
        frozenMobAi.clear();
        frozenDayTimes.clear();

        for (ServerLevel level : caster.server.getAllLevels()) {
            frozenDayTimes.put(level.dimension(), level.getDayTime());
            for (Entity entity : level.getAllEntities()) {
                if (entity.getUUID().equals(casterUuid)) continue;
                frozenPositions.put(entity.getUUID(), entity.position());
                frozenVelocities.put(entity.getUUID(), entity.getDeltaMovement());
                if (entity instanceof Mob mob) {
                    frozenMobAi.put(mob.getUUID(), mob.isNoAi());
                    mob.getNavigation().stop();
                    mob.setNoAi(true);
                }
            }
        }

        broadcast(caster.server, "Время остановлено игроком " + caster.getName().getString() + ".");
    }

    private void disableTimeStop(MinecraftServer server) {
        for (ServerLevel level : server.getAllLevels()) {
            for (Entity entity : level.getAllEntities()) {
                if (entity.getUUID().equals(casterUuid)) continue;

                Vec3 velocity = frozenVelocities.get(entity.getUUID());
                if (velocity != null) {
                    entity.setDeltaMovement(velocity);
                    entity.hurtMarked = true;
                }
                if (entity instanceof Mob mob) {
                    Boolean hadNoAi = frozenMobAi.get(mob.getUUID());
                    if (hadNoAi != null) {
                        mob.setNoAi(hadNoAi);
                    }
                }
            }
        }

        timeStopped = false;
        casterUuid = null;
        frozenPositions.clear();
        frozenVelocities.clear();
        frozenMobAi.clear();
        frozenDayTimes.clear();

        broadcast(server, "Время запущено.");
    }

    private void broadcast(MinecraftServer server, String message) {
        server.getPlayerList().broadcastSystemMessage(Component.literal(message), false);
    }
}
