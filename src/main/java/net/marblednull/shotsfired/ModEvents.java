package net.marblednull.shotsfired;

import com.mojang.logging.LogUtils;
import net.marblednull.shotsfired.config.EntityBlacklist;
import net.marblednull.shotsfired.config.TACZConfig;
import net.marblednull.shotsfired.config.TACZEjectionConfig;
import net.marblednull.shotsfired.config.TACZReloadConfig;
import net.marblednull.shotsfired.util.DropData;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.items.ItemHandlerHelper;
import net.minecraftforge.registries.ForgeRegistries;
import org.slf4j.Logger;

import java.util.Map;

import static net.marblednull.shotsfired.util.LaunchItemUtil.spawnAndLaunchItem;

@Mod.EventBusSubscriber(modid = ShotsFired.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public class ModEvents {
    ///  Main class that handles the casing firing sequence and casing creation, while item physics are gotten from a util.
    private static final Logger LOGGER = LogUtils.getLogger();

    private static final RandomSource randomBulletChance = RandomSource.create();

    //help from and credit to Leducklet/Corrineduck and ChatGPT smh

    public static void spawnCasing(com.tacz.guns.api.event.common.GunFireEvent gunEvent, Item casingItem, String gunId) {
        //Create casing entity with velocity

        Map<String, TACZEjectionConfig.EjectionInfo> ejectionConfigMap = TACZEjectionConfig.EJECTION_MAP.get();
        TACZEjectionConfig.EjectionInfo ejectionInfoByGun;
        if (ejectionConfigMap.containsKey(gunId)) {
            ejectionInfoByGun = ejectionConfigMap.get(gunId);
        } else {
            ejectionInfoByGun = ejectionConfigMap.get("fallback");
        }

        // stuff for the spawn and launch method
        LivingEntity shooter = gunEvent.getShooter();
        double forwardOffset = ejectionInfoByGun.offsetX();
        double sideOffset = ejectionInfoByGun.offsetY();
        double upOffset = ejectionInfoByGun.offsetZ();
        double yawOffset = ejectionInfoByGun.rotationYawDeg();
        double pitchOffset = ejectionInfoByGun.rotationPitchDeg();
        double rollOffset = ejectionInfoByGun.rotationRollDeg();
        double velocity = ejectionInfoByGun.velocity();

        spawnAndLaunchItem(shooter, forwardOffset, sideOffset, upOffset, yawOffset, pitchOffset, rollOffset, velocity, casingItem);
    }
    //TODO something like this could theoretically be used for a backpack upgrade later down the line so the player can deposit casings directly into backpack
    /**
     * Attempt to deposit the casing below the sentry, but launch it as usual if no suitable container is found
     * @param gunEvent GunFireEvent
     * @param casingItem casing item from map
     * @param gunId gun ID from event
     */
    public static void tryDepositCasing(com.tacz.guns.api.event.common.GunFireEvent gunEvent, Item casingItem, String gunId) {
        if (gunEvent.getShooter().level().getBlockEntity(gunEvent.getShooter().getOnPos()) != null) {
            boolean result = insertInto(gunEvent.getShooter().level().getBlockEntity(gunEvent.getShooter().getOnPos()), casingItem.getDefaultInstance());
            if (result) {
                return;
            }
        }
        // all other checks failed, launch casing as normal
        spawnCasing(gunEvent, casingItem, gunId);
    }

    private static boolean insertInto(BlockEntity be, ItemStack stack) {
        BlockEntity below = be.getLevel().getBlockEntity(be.getBlockPos().below());
        if (below == null) {
            return false;
        }
        boolean isContainer = below.getCapability(ForgeCapabilities.ITEM_HANDLER, Direction.UP).isPresent();
        if (isContainer) {
            ItemStack remainder = below
                    .getCapability(ForgeCapabilities.ITEM_HANDLER, Direction.UP)
                    .resolve()
                    .map(handler -> ItemHandlerHelper.insertItemStacked(handler, stack, false))
                    .orElse(stack);
            return remainder.isEmpty();
        }
        return false;
    }

    public static void spawnReloadCasing(com.tacz.guns.api.event.common.GunReloadEvent gunEvent, Item casingItem, TACZEjectionConfig.EjectionInfo ejectionInfoByGun) {
        //Create casing entity
        LivingEntity player = gunEvent.getEntity();
        double forwardOffset = ejectionInfoByGun.offsetX();
        double sideOffset = ejectionInfoByGun.offsetY();
        double upOffset = ejectionInfoByGun.offsetZ();
        double yawOffset = ejectionInfoByGun.rotationYawDeg();
        double pitchOffset = ejectionInfoByGun.rotationPitchDeg();
        double rollOffset = ejectionInfoByGun.rotationRollDeg();
        double velocity = ejectionInfoByGun.velocity();

        spawnAndLaunchItem(player, forwardOffset, sideOffset, upOffset, yawOffset, pitchOffset, rollOffset, velocity, casingItem);
    }

    @SubscribeEvent
    public static void weaponShootEvent(com.tacz.guns.api.event.common.GunFireEvent gunEvent) {
        if (gunEvent.getLogicalSide().isServer()) {
            // return early if the shooter is in the blacklist
            for (String entityIdString : EntityBlacklist.BLACKLIST.get()) {
                if (gunEvent.getShooter().getType() == ForgeRegistries.ENTITY_TYPES.getValue(new ResourceLocation(entityIdString))) {
                    return;
                }
            }

            Map<String, DropData> gunItemMap = TACZConfig.TACZ.get();
            // Get the GunId from the event
            String gunId = gunEvent.getGunItemStack().getTag().getString("GunId");
            // Check if the GunId exists in the map
            if (gunItemMap.containsKey(gunId)) {
                // Get the item associated with the GunId
                Item casingItem = ForgeRegistries.ITEMS.getValue(new ResourceLocation(gunItemMap.get(gunId).item));
                // create new itemstack from the retrieved GunId
                // The chance the item will drop from the gun
                float dropChance = gunItemMap.get(gunId).chance;
                if (dropChance < randomBulletChance.nextFloat() * 100) {
                    return;
                }
                // Check for a fake player
                if (gunEvent.getShooter() instanceof FakePlayer fakePlayer) {
                    // Check if the fake player is the "Create: Sentry Mechanical Arm" sentry
                    // the fake player class they use is private, so I think this is the next best option?
                    if (gunEvent.getShooter().getClass().getName() == "euphy.upo.sentrymechanicalarm.util.SentryFakePlayer$RobustFakePlayer") {
                        tryDepositCasing(gunEvent, casingItem, gunId);
                    }
                } else {
                    spawnCasing(gunEvent, casingItem, gunId);
                }
            } else if ((TACZReloadConfig.TACZ_RELOAD.get()).containsKey(gunId)) {
                ItemStack gun = gunEvent.getGunItemStack();

                // for the first time when fired
                if (gun.getTag() == null) {
                    CompoundTag tag = gun.getOrCreateTag();
                    tag.putInt("shot", 0);
                }

                CompoundTag tag = gun.getOrCreateTag();
                int timesShot = gun.getTag().getInt("shot");
                tag.putInt("shot", timesShot + 1);
            }
        }
    }

    @SubscribeEvent
    public static void weaponReloadEvent(com.tacz.guns.api.event.common.GunReloadEvent gunEvent) {
        if (gunEvent.getLogicalSide().isServer()) {
            for (String entityIdString : EntityBlacklist.BLACKLIST.get()) {
                if (gunEvent.getEntity().getType() == ForgeRegistries.ENTITY_TYPES.getValue(new ResourceLocation(entityIdString))) {
                    return;
                }
            }

            Map<String, DropData> reloadItemMap = TACZReloadConfig.TACZ_RELOAD.get();
            // Get the GunId from the event
            String gunId = gunEvent.getGunItemStack().getTag().getString("GunId");
            // Check if the GunId exists in the map
            if (reloadItemMap.containsKey(gunId)) {
                // Get the item associated with the GunId
                Item casingItem = ForgeRegistries.ITEMS.getValue(new ResourceLocation(reloadItemMap.get(gunId).item));
                // The chance the item will drop from the gun
                float dropChance = reloadItemMap.get(gunId).chance;
                if (dropChance < randomBulletChance.nextFloat() * 100) {
                    return;
                }

                Map<String, TACZEjectionConfig.EjectionInfo> ejectionConfigMap = TACZEjectionConfig.EJECTION_MAP.get();
                TACZEjectionConfig.EjectionInfo ejectionInfoByGun;
                if (ejectionConfigMap.containsKey(gunId)) {
                    ejectionInfoByGun = ejectionConfigMap.get(gunId);
                } else {
                    ejectionInfoByGun = ejectionConfigMap.get("fallback");
                    // LOGGER.warn("No ejection config found for {}, using fallback config", gunId); Deprecated by request
                }

                ItemStack gun = gunEvent.getGunItemStack();
                int timesShot = gun.getTag().getInt("shot");

                for (int i = 0; i < timesShot; ++i) {
                    spawnReloadCasing(gunEvent, casingItem, ejectionInfoByGun);
                }

                CompoundTag tag = gun.getOrCreateTag();
                tag.putInt("shot", 0);
            }
        } // end of gunItemMap,gunId check, and casing spawning
    }
}
