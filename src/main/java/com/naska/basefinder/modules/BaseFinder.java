package com.naska.basefinder.modules;

import com.naska.basefinder.BaseFinderAddon;
import meteordevelopment.meteorclient.MeteorClient;
import meteordevelopment.meteorclient.events.game.GameJoinedEvent;
import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.ShapeMode;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.utils.render.RenderUtils;
import meteordevelopment.meteorclient.utils.render.color.SettingColor;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.*;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.WorldChunk;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.*;

/**
 * Scans chunks the client has loaded and flags the ones that look like a player base.
 *
 * Signals counted per chunk:
 *  1. Storage:    chests, barrels, shulkers, furnaces, hoppers, brewing stands
 *  2. Blocks:     a configurable list of blocks that rarely generate naturally
 *  3. Indicators: signs, beds, banners, beacons, enchanting tables, conduits
 *  4. Entities:   item frames, armor stands, minecarts (stacked/parked minecarts are a classic stash tell)
 *
 * A chunk is flagged when any single signal reaches its threshold, or when the weighted
 * total score reaches min-score.
 */
public class BaseFinder extends Module {
    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgBlocks = settings.createGroup("Player Blocks");
    private final SettingGroup sgSignals = settings.createGroup("Other Signals");
    private final SettingGroup sgOutput = settings.createGroup("Output");
    private final SettingGroup sgRender = settings.createGroup("Render");

    // General
    private final Setting<Integer> scanRadius = sgGeneral.add(new IntSetting.Builder()
        .name("scan-radius")
        .description("How many chunks around you to scan. Never goes past your render distance.")
        .defaultValue(32)
        .min(2)
        .sliderRange(2, 32)
        .build());

    private final Setting<Integer> chunksPerTick = sgGeneral.add(new IntSetting.Builder()
        .name("chunks-per-tick")
        .description("Chunks scanned each tick. Lower this if you get lag spikes.")
        .defaultValue(2)
        .min(1)
        .sliderRange(1, 10)
        .build());

    private final Setting<Integer> minStorage = sgGeneral.add(new IntSetting.Builder()
        .name("min-storage")
        .description("Storage blocks (chests, barrels, shulkers, furnaces, hoppers...) in one chunk to flag it. 0 disables.")
        .defaultValue(4)
        .min(0)
        .sliderRange(0, 30)
        .build());

    private final Setting<Boolean> ignoreLoneChests = sgGeneral.add(new BoolSetting.Builder()
        .name("ignore-lone-chests")
        .description("Ignore chunks whose only storage is one or two chests (dungeons, mineshafts, ruins).")
        .defaultValue(true)
        .build());

    private final Setting<Integer> minScore = sgGeneral.add(new IntSetting.Builder()
        .name("min-score")
        .description("Flag a chunk when its combined score reaches this. Score = storage x3 + player blocks x1 + indicators x2 + entities x3. 0 disables.")
        .defaultValue(12)
        .min(0)
        .sliderRange(0, 60)
        .build());

    // Player blocks
    private final Setting<Integer> minBlocks = sgBlocks.add(new IntSetting.Builder()
        .name("min-player-blocks")
        .description("Blocks from the list below in one chunk to flag it. 0 disables.")
        .defaultValue(8)
        .min(0)
        .sliderRange(0, 100)
        .build());

    private final Setting<List<Block>> playerBlocks = sgBlocks.add(new BlockListSetting.Builder()
        .name("player-blocks")
        .description("Blocks that rarely generate naturally. Add torches/doors/etc. for a more sensitive search.")
        .defaultValue(
            Blocks.GLASS, Blocks.GLASS_PANE, Blocks.TNT, Blocks.OBSERVER, Blocks.PISTON, Blocks.STICKY_PISTON,
            Blocks.REPEATER, Blocks.COMPARATOR, Blocks.DISPENSER, Blocks.DROPPER, Blocks.HOPPER,
            Blocks.REDSTONE_BLOCK, Blocks.BEACON, Blocks.ENCHANTING_TABLE, Blocks.ANVIL,
            Blocks.IRON_BLOCK, Blocks.GOLD_BLOCK, Blocks.DIAMOND_BLOCK, Blocks.EMERALD_BLOCK, Blocks.NETHERITE_BLOCK,
            Blocks.WHITE_CONCRETE, Blocks.BLACK_CONCRETE, Blocks.GRAY_CONCRETE, Blocks.LIGHT_GRAY_CONCRETE
        )
        .build());

    // Other signals
    private final Setting<Integer> minIndicators = sgSignals.add(new IntSetting.Builder()
        .name("min-indicators")
        .description("Signs, beds, banners, beacons, enchanting tables and conduits in one chunk to flag it. 0 disables.")
        .defaultValue(6)
        .min(0)
        .sliderRange(0, 30)
        .build());

    private final Setting<Integer> minEntities = sgSignals.add(new IntSetting.Builder()
        .name("min-entities")
        .description("Item frames, armor stands and minecarts in one chunk to flag it. Only entities your client has loaded count. 0 disables.")
        .defaultValue(4)
        .min(0)
        .sliderRange(0, 30)
        .build());

    private final Setting<Integer> entityInterval = sgSignals.add(new IntSetting.Builder()
        .name("entity-scan-interval")
        .description("Ticks between entity scans.")
        .defaultValue(40)
        .min(5)
        .sliderRange(5, 200)
        .visible(() -> minEntities.get() > 0)
        .build());

    // Output
    private final Setting<Boolean> chatMessages = sgOutput.add(new BoolSetting.Builder()
        .name("chat-messages")
        .description("Print coordinates in chat when a base is found.")
        .defaultValue(true)
        .build());

    private final Setting<Boolean> saveToFile = sgOutput.add(new BoolSetting.Builder()
        .name("save-to-file")
        .description("Append finds to meteor-client/base-finder/<server>.txt")
        .defaultValue(true)
        .build());

    // Render
    private final Setting<Boolean> renderBoxes = sgRender.add(new BoolSetting.Builder()
        .name("boxes")
        .description("Draw a box around each found base.")
        .defaultValue(true)
        .build());

    private final Setting<ShapeMode> shapeMode = sgRender.add(new EnumSetting.Builder<ShapeMode>()
        .name("shape-mode")
        .defaultValue(ShapeMode.Both)
        .visible(renderBoxes::get)
        .build());

    private final Setting<SettingColor> sideColor = sgRender.add(new ColorSetting.Builder()
        .name("side-color")
        .defaultValue(new SettingColor(255, 60, 60, 35))
        .visible(renderBoxes::get)
        .build());

    private final Setting<SettingColor> lineColor = sgRender.add(new ColorSetting.Builder()
        .name("line-color")
        .defaultValue(new SettingColor(255, 60, 60, 255))
        .visible(renderBoxes::get)
        .build());

    private final Setting<Boolean> tracers = sgRender.add(new BoolSetting.Builder()
        .name("tracers")
        .description("Draw a line from your crosshair to each found base.")
        .defaultValue(true)
        .build());

    private final Setting<SettingColor> tracerColor = sgRender.add(new ColorSetting.Builder()
        .name("tracer-color")
        .defaultValue(new SettingColor(255, 200, 0, 200))
        .visible(tracers::get)
        .build());

    /** Everything we know about one chunk. */
    private static class Data {
        int storage, blocks, indicators, entities;
        boolean flagged;
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, minZ = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;

        void include(double x1, double y1, double z1, double x2, double y2, double z2) {
            minX = Math.min(minX, x1); minY = Math.min(minY, y1); minZ = Math.min(minZ, z1);
            maxX = Math.max(maxX, x2); maxY = Math.max(maxY, y2); maxZ = Math.max(maxZ, z2);
        }

        void includeBlock(int x, int y, int z) {
            include(x, y, z, x + 1, y + 1, z + 1);
        }

        double cx() { return (minX + maxX) / 2; }
        double cy() { return (minY + maxY) / 2; }
        double cz() { return (minZ + maxZ) / 2; }
    }

    private static final Set<EntityType<?>> BASE_ENTITIES = Set.of(
        EntityType.ITEM_FRAME, EntityType.GLOW_ITEM_FRAME, EntityType.ARMOR_STAND,
        EntityType.MINECART, EntityType.CHEST_MINECART, EntityType.HOPPER_MINECART
    );

    private final Set<ChunkPos> scanned = new HashSet<>();
    private final Map<ChunkPos, Data> data = new HashMap<>();
    private int flaggedCount;
    private int entityTimer;

    public BaseFinder() {
        super(BaseFinderAddon.CATEGORY, "base-finder", "Scans loaded chunks and flags likely player bases.");
    }

    @Override
    public void onActivate() {
        reset();
    }

    @Override
    public void onDeactivate() {
        reset();
    }

    @EventHandler
    private void onGameJoined(GameJoinedEvent event) {
        reset();
    }

    private void reset() {
        scanned.clear();
        data.clear();
        flaggedCount = 0;
        entityTimer = 0;
    }

    @EventHandler
    private void onTick(TickEvent.Post event) {
        if (mc.world == null || mc.player == null) return;

        scanChunks();

        if (minEntities.get() > 0 && ++entityTimer >= entityInterval.get()) {
            entityTimer = 0;
            scanEntities();
        }
    }

    private void scanChunks() {
        int radius = Math.min(scanRadius.get(), mc.options.getViewDistance().getValue());
        ChunkPos center = mc.player.getChunkPos();
        int budget = chunksPerTick.get();

        // Walk outward in rings so the nearest chunks get scanned first.
        for (int r = 0; r <= radius && budget > 0; r++) {
            for (int dx = -r; dx <= r && budget > 0; dx++) {
                for (int dz = -r; dz <= r && budget > 0; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;

                    ChunkPos pos = new ChunkPos(center.x + dx, center.z + dz);
                    if (scanned.contains(pos)) continue;

                    WorldChunk chunk = mc.world.getChunkManager().getWorldChunk(pos.x, pos.z);
                    if (chunk == null) continue; // not loaded yet, try again next tick

                    scanned.add(pos);
                    budget--;
                    scanChunk(chunk);
                }
            }
        }
    }

    private void scanChunk(WorldChunk chunk) {
        ChunkPos cpos = chunk.getPos();
        Data d = data.get(cpos);
        if (d == null) d = new Data();

        // Block entities: storage + indicators
        int storage = 0, indicators = 0;
        for (BlockEntity be : chunk.getBlockEntities().values()) {
            boolean isStorage = isStorage(be);
            boolean isIndicator = !isStorage && isIndicator(be);
            if (!isStorage && !isIndicator) continue;

            if (isStorage) storage++; else indicators++;
            BlockPos p = be.getPos();
            d.includeBlock(p.getX(), p.getY(), p.getZ());
        }

        // Player-placed block list
        int hits = 0;
        if (minBlocks.get() > 0 || minScore.get() > 0) {
            Set<Block> targets = new HashSet<>(playerBlocks.get());
            if (!targets.isEmpty()) {
                ChunkSection[] sections = chunk.getSectionArray();

                for (int i = 0; i < sections.length; i++) {
                    ChunkSection section = sections[i];
                    if (section == null || section.isEmpty()) continue;
                    // Fast skip: palette says none of our blocks exist in this 16x16x16 section.
                    if (!section.hasAny(state -> targets.contains(state.getBlock()))) continue;

                    int baseY = (chunk.getBottomSectionCoord() + i) << 4;
                    for (int x = 0; x < 16; x++) {
                        for (int y = 0; y < 16; y++) {
                            for (int z = 0; z < 16; z++) {
                                if (!targets.contains(section.getBlockState(x, y, z).getBlock())) continue;
                                hits++;
                                d.includeBlock(cpos.getStartX() + x, baseY + y, cpos.getStartZ() + z);
                            }
                        }
                    }
                }
            }
        }

        d.storage = storage;
        d.blocks = hits;
        d.indicators = indicators;

        if (storage + hits + indicators > 0 || d.entities > 0) {
            data.put(cpos, d);
            evaluate(cpos, d);
        }
    }

    private void scanEntities() {
        // Entity counts are rebuilt each pass because entities move and despawn.
        for (Data d : data.values()) d.entities = 0;

        Set<ChunkPos> touched = new HashSet<>();
        for (Entity entity : mc.world.getEntities()) {
            if (!BASE_ENTITIES.contains(entity.getType())) continue;

            ChunkPos cpos = entity.getChunkPos();
            Data d = data.computeIfAbsent(cpos, k -> new Data());
            d.entities++;
            d.include(entity.getX() - 0.5, entity.getY(), entity.getZ() - 0.5,
                entity.getX() + 0.5, entity.getY() + 1, entity.getZ() + 0.5);
            touched.add(cpos);
        }

        for (ChunkPos cpos : touched) evaluate(cpos, data.get(cpos));
    }

    private static boolean isStorage(BlockEntity be) {
        return be instanceof ChestBlockEntity          // chest + trapped chest
            || be instanceof BarrelBlockEntity
            || be instanceof ShulkerBoxBlockEntity
            || be instanceof EnderChestBlockEntity
            || be instanceof HopperBlockEntity
            || be instanceof DispenserBlockEntity      // dropper extends dispenser
            || be instanceof AbstractFurnaceBlockEntity
            || be instanceof BrewingStandBlockEntity;
    }

    private static boolean isIndicator(BlockEntity be) {
        return be instanceof SignBlockEntity           // signs + hanging signs
            || be instanceof BedBlockEntity
            || be instanceof BannerBlockEntity
            || be instanceof BeaconBlockEntity
            || be instanceof EnchantingTableBlockEntity
            || be instanceof ConduitBlockEntity;
    }

    private int score(Data d) {
        return d.storage * 3 + d.blocks + d.indicators * 2 + d.entities * 3;
    }

    private void evaluate(ChunkPos cpos, Data d) {
        if (d.flagged) return;

        boolean storageHit = minStorage.get() > 0 && d.storage >= minStorage.get();
        if (storageHit && ignoreLoneChests.get() && d.storage <= 2) storageHit = false;
        boolean blockHit = minBlocks.get() > 0 && d.blocks >= minBlocks.get();
        boolean indicatorHit = minIndicators.get() > 0 && d.indicators >= minIndicators.get();
        boolean entityHit = minEntities.get() > 0 && d.entities >= minEntities.get();
        boolean scoreHit = minScore.get() > 0 && score(d) >= minScore.get();

        if (!storageHit && !blockHit && !indicatorHit && !entityHit && !scoreHit) return;

        d.flagged = true;
        flaggedCount++;
        report(d);
    }

    private void report(Data d) {
        int x = (int) d.cx(), y = (int) d.cy(), z = (int) d.cz();
        String dim = mc.world.getRegistryKey().getValue().getPath();
        String msg = String.format(
            "Possible base at %d, %d, %d (%s) - score %d [%d storage, %d blocks, %d indicators, %d entities]",
            x, y, z, dim, score(d), d.storage, d.blocks, d.indicators, d.entities);

        if (chatMessages.get()) info(msg);
        if (saveToFile.get()) save(msg);
    }

    private void save(String line) {
        try {
            String server = mc.getCurrentServerEntry() != null ? mc.getCurrentServerEntry().address : "singleplayer";
            server = server.replaceAll("[^a-zA-Z0-9._-]", "_");

            File dir = new File(MeteorClient.FOLDER, "base-finder");
            if (!dir.exists() && !dir.mkdirs()) return;

            Files.writeString(new File(dir, server + ".txt").toPath(), line + System.lineSeparator(),
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            BaseFinderAddon.LOG.warn("Could not save base find", e);
        }
    }

    @EventHandler
    private void onRender(Render3DEvent event) {
        if (flaggedCount == 0) return;

        for (Data d : data.values()) {
            if (!d.flagged) continue;

            if (renderBoxes.get()) {
                event.renderer.box(d.minX, d.minY, d.minZ, d.maxX, d.maxY, d.maxZ,
                    sideColor.get(), lineColor.get(), shapeMode.get(), 0);
            }
            if (tracers.get()) {
                event.renderer.line(RenderUtils.center.x, RenderUtils.center.y, RenderUtils.center.z,
                    d.cx(), d.cy(), d.cz(), tracerColor.get());
            }
        }
    }

    @Override
    public String getInfoString() {
        return Integer.toString(flaggedCount);
    }
}
