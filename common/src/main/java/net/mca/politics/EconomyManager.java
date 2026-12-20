package net.mca.politics;

import net.minecraft.nbt.NbtCompound;
import net.mca.entity.VillagerEntityMCA;
import net.mca.server.world.data.Building;
import net.mca.server.world.data.Village;
import net.mca.server.world.data.VillageManager;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.world.PersistentState;

/**
 * Lightweight world economy simulation. Values are persisted and exposed for the politics / town
 * management screens. A recession is a world event, not a purely cosmetic notification.
 */
public class EconomyManager extends PersistentState {
    private static final long UPDATE_INTERVAL = 12000L;
    private static final int RECESSION_MIN_DAYS = 14;
    private static final int RECESSION_MAX_DAYS = 42;

    private final ServerWorld world;
    private int economicHealth = 68;
    private int unemployment = 8;
    private int homelessness = 4;
    private int housingDemand = 35;
    private int businessConfidence = 62;
    private boolean recession;
    private int recessionDaysRemaining;
    private long lastUpdate;
    private int openBusinesses;
    private int closedBusinesses;
    private int commercialProperties;

    public static EconomyManager get(ServerWorld world) {
        return world.getPersistentStateManager().getOrCreate(
                nbt -> new EconomyManager(world, nbt),
                () -> new EconomyManager(world),
                "mca_economy"
        );
    }

    private EconomyManager(ServerWorld world) {
        this.world = world;
        lastUpdate = world.getTime();
    }

    private EconomyManager(ServerWorld world, NbtCompound nbt) {
        this.world = world;
        economicHealth = clamp(nbt.getInt("health"), 0, 100);
        unemployment = clamp(nbt.getInt("unemployment"), 0, 100);
        homelessness = clamp(nbt.getInt("homelessness"), 0, 100);
        housingDemand = clamp(nbt.getInt("housingDemand"), 0, 100);
        businessConfidence = clamp(nbt.getInt("businessConfidence"), 0, 100);
        recession = nbt.getBoolean("recession");
        recessionDaysRemaining = Math.max(0, nbt.getInt("recessionDaysRemaining"));
        lastUpdate = nbt.getLong("lastUpdate");
        openBusinesses = Math.max(0, nbt.getInt("openBusinesses"));
        closedBusinesses = Math.max(0, nbt.getInt("closedBusinesses"));
        commercialProperties = Math.max(0, nbt.getInt("commercialProperties"));
    }

    public void tick() {
        long now = world.getTime();
        if (now - lastUpdate < UPDATE_INTERVAL) return;
        lastUpdate = now;
        updateBusinesses(now);

        if (recession) {
            economicHealth = clamp(economicHealth - 2, 0, 100);
            unemployment = clamp(unemployment + 2, 0, 100);
            businessConfidence = clamp(businessConfidence - 3, 0, 100);
            homelessness = clamp(homelessness + 1, 0, 100);
            housingDemand = clamp(housingDemand - 1, 0, 100);
            recessionDaysRemaining--;
            if (recessionDaysRemaining <= 0) recession = false;
        } else {
            economicHealth = clamp(economicHealth + 1, 0, 100);
            unemployment = clamp(unemployment - 1, 0, 100);
            businessConfidence = clamp(businessConfidence + 1, 0, 100);
            homelessness = clamp(homelessness - (housingDemand > 65 ? 0 : 1), 0, 100);
            housingDemand = clamp(housingDemand + (economicHealth > 65 ? 1 : 0), 0, 100);

            // Downturns become more likely when confidence or economic health is already weak.
            int risk = 3 + (100 - economicHealth) / 3 + (100 - businessConfidence) / 4;
            if (world.random.nextInt(100) < risk) {
                recession = true;
                recessionDaysRemaining = RECESSION_MIN_DAYS
                        + world.random.nextInt(RECESSION_MAX_DAYS - RECESSION_MIN_DAYS + 1);
            }
        }
        markDirty();
    }

    /** Simulates NPC-owned businesses and commercial property once per in-game day. */
    private void updateBusinesses(long now) {
        openBusinesses = 0;
        closedBusinesses = 0;
        commercialProperties = 0;
        VillageManager villages = VillageManager.get(world);
        for (Village village : villages) {
            for (Building building : village.getBuildings().values()) {
                String type = building.getType();
                if (!isCommercial(type)) continue;
                commercialProperties++;

                if (building.getBusinessName().isEmpty()) {
                    String owner = findNearbyOwner(building);
                    String name = makeBusinessName(type, building.getId());
                    int value = Math.max(350, building.getSize() * 18);
                    int jobs = Math.max(1, Math.min(12, building.getSize() / 30));
                    building.initializeBusiness(name, owner, value, jobs, now);
                }

                int funds = building.getBusinessFunds();
                int jobs = building.getEmployeeCount();
                boolean open = building.isBusinessOpen();
                int baseRevenue = Math.max(15, building.getPropertyValue() / 18);
                int revenue = open ? (recession ? baseRevenue / 2 : baseRevenue) : 0;
                int operatingCost = Math.max(10, jobs * 12);
                funds += revenue - operatingCost;

                if (recession && open && funds < 0 && world.random.nextInt(100) < 18) {
                    open = false;
                    jobs = Math.max(0, jobs / 2);
                } else if (!recession && !open && funds > 100 && world.random.nextInt(100) < 22) {
                    open = true;
                    jobs = Math.max(1, jobs);
                }
                if (open) openBusinesses++; else closedBusinesses++;
                int value = Math.max(100, building.getPropertyValue() + (open && !recession ? 4 : -8));
                building.updateBusiness(findNearbyOwner(building), Math.max(0, funds), revenue, jobs, value, open, now);
            }
        }
        // A weak local economy feeds back into the world indicators without making one empty village fatal.
        if (commercialProperties > 0) {
            int closureRate = (closedBusinesses * 100) / commercialProperties;
            businessConfidence = clamp(businessConfidence - closureRate / 20 + (openBusinesses > closedBusinesses ? 1 : 0), 0, 100);
            unemployment = clamp(unemployment + (closedBusinesses > 0 ? 1 : 0) - (openBusinesses > closedBusinesses ? 1 : 0), 0, 100);
            homelessness = clamp(homelessness + (unemployment > 25 ? 1 : 0), 0, 100);
        }
    }

    private String findNearbyOwner(Building building) {
        BlockPos center = building.getCenter();
        Box area = new Box(center).expand(32, 12, 32);
        return world.getEntitiesByClass(VillagerEntityMCA.class, area, entity -> !entity.isBaby()).stream()
                .min(java.util.Comparator.comparingDouble(entity -> entity.squaredDistanceTo(center.getX(), center.getY(), center.getZ())))
                .map(entity -> entity.getName().getString())
                .orElse("Local proprietor");
    }

    private static boolean isCommercial(String type) {
        return type.equals("commercial_space") || type.equals("office_space") || type.equals("music_store")
                || type.equals("bakery") || type.equals("butcher") || type.equals("blacksmith")
                || type.equals("toolsmith") || type.equals("weaving_mill") || type.equals("bookkeeper")
                || type.equals("mason") || type.equals("cartographer") || type.equals("fletcher")
                || type.equals("armorer") || type.equals("weaponsmith") || type.equals("leatherworker");
    }

    private static String makeBusinessName(String type, int id) {
        String[] prefixes = {"Oak &", "Cedar", "Market Street", "Brightday", "Cornerstone", "Northstar", "Pine &", "Foundry"};
        String[] suffixes = {"Trading", "Mercantile", "Works", "Collective", "Company", "Supply", "Services", "Exchange"};
        String label = type.replace('_', ' ');
        return prefixes[Math.floorMod(id, prefixes.length)] + " " + suffixes[Math.floorMod(id / 2, suffixes.length)]
                + " — " + label;
    }

    public int getOpenBusinesses() { return openBusinesses; }
    public int getClosedBusinesses() { return closedBusinesses; }
    public int getCommercialProperties() { return commercialProperties; }
    public int getEconomicHealth() { return economicHealth; }
    public int getUnemployment() { return unemployment; }
    public int getHomelessness() { return homelessness; }
    public int getHousingDemand() { return housingDemand; }
    public int getBusinessConfidence() { return businessConfidence; }
    public boolean isRecession() { return recession; }
    public int getRecessionDaysRemaining() { return recessionDaysRemaining; }

    @Override
    public NbtCompound writeNbt(NbtCompound nbt) {
        nbt.putInt("health", economicHealth);
        nbt.putInt("unemployment", unemployment);
        nbt.putInt("homelessness", homelessness);
        nbt.putInt("housingDemand", housingDemand);
        nbt.putInt("businessConfidence", businessConfidence);
        nbt.putBoolean("recession", recession);
        nbt.putInt("recessionDaysRemaining", recessionDaysRemaining);
        nbt.putLong("lastUpdate", lastUpdate);
        nbt.putInt("openBusinesses", openBusinesses);
        nbt.putInt("closedBusinesses", closedBusinesses);
        nbt.putInt("commercialProperties", commercialProperties);
        return nbt;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
