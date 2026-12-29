package dev.rattlecore.client;

import com.mojang.blaze3d.platform.NativeImage;
import dev.rattlecore.RattleConfig;
import dev.rattlecore.RattleMixinPlugin;
import dev.rattlecore.RattleNative;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import java.io.InputStream;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Interactive zero-dependency 3-tab Dashboard & Settings UI for RattleCore.
 *
 * <ul>
 *   <li>Tab 0: Live Telemetry Overview, CPU ISA badges, 60-sample activity sparkline, and mod coexistence status</li>
 *   <li>Tab 1: Responsive scrollable Settings Editor with always-visible status/footer bars and atomic hot-save</li>
 *   <li>Tab 2: Real-time Head-to-Head Benchmark Lab (Java vs Native) & 7-Crate Formal Verification Matrix</li>
 * </ul>
 */
public final class RattleCoreScreen extends Screen {
    private static final int TAB_OVERVIEW = 0;
    private static final int TAB_SETTINGS = 1;
    private static final int TAB_BENCH = 2;
    public static final int SETTINGS_ROWS = 4;
    private static final int OVERVIEW_CONTENT_HEIGHT = 205;
    private static final int BENCH_CONTENT_HEIGHT = 212;
    private static ResourceLocation cachedIconTexture;
    private static boolean iconLoadAttempted;

    private static ResourceLocation getIconTexture() {
        if (!iconLoadAttempted) {
            iconLoadAttempted = true;
            try (InputStream in = RattleCoreScreen.class.getResourceAsStream("/assets/rattlecore/icon.png")) {
                if (in != null) {
                    NativeImage img = NativeImage.read(in);
                    DynamicTexture tex = null;
                    boolean registered = false;
                    try {
                        Minecraft mc = Minecraft.getInstance();
                        if (mc != null && mc.getTextureManager() != null) {
                            tex = new DynamicTexture(img);
                            cachedIconTexture = mc.getTextureManager().register("rattlecore_icon", tex);
                            registered = true;
                        }
                    } finally {
                        if (!registered) {
                            if (tex != null) {
                                tex.close();
                            } else {
                                img.close();
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return cachedIconTexture;
    }

    // Cyan / Emerald Formal Verification Palette
    private static final int COL_BACKDROP = 0xD0060B14;
    private static final int COL_PANEL = 0xEE0D1524;
    private static final int COL_CARD = 0xEE131E33;
    private static final int COL_CARD_ALT = 0xEE101A2C;
    private static final int COL_BORDER = 0xFF1F3354;
    private static final int COL_ACCENT = 0xFF38BDF8;
    private static final int COL_ACCENT_DIM = 0xFF0EA5E9;
    private static final int COL_EMERALD = 0xFF10B981;
    private static final int COL_AMBER = 0xFFF59E0B;
    private static final int COL_ROSE = 0xFFF43F5E;
    private static final int COL_TEXT = 0xFFF1F5F9;
    private static final int COL_MUTED = 0xFF94A3B8;
    private static final int COL_DIM = 0xFF64748B;

    private static final String[][] PROOF_MATRIX = {
            {"rattle-mc-storage", "6", "100% (16/16)", "BitStorage / DataLayer"},
            {"rattle-mc-wire", "5", "100% (11/11)", "LongArray / VarInt / BlockPos"},
            {"rattle-unpack", "8", "100% (18/18)", "Unpack / Heightmap scanU4"},
            {"rattle-pack", "6", "100% (4/4)", "Paletted Pack / Remap / Count"},
            {"rattle-nibble", "6", "100% (26/26)", "SWAR Nibble Light Layers"},
            {"rattle-light-closest", "6", "100% (12/12)", "Biome Closest4 / Sky Light"},
            {"rattle-java-properties", "8", "100% (73/73)", "Calendar & Properties Codec"}
    };

    private static boolean languageInitialized = false;
    private static boolean zhMode = true;
    private static final double[] SPARKLINE = new double[60];
    private static long lastSampleMs = 0L;
    private static long lastTotalOps = -1L;
    private static long lastUnpack = 0L, lastCount = 0L, lastCopy = 0L, lastHm = 0L, lastWire = 0L, lastDl = 0L;
    private static double rateUnpack = 0, rateCount = 0, rateCopy = 0, rateHm = 0, rateWire = 0, rateDl = 0;

    private final Screen parent;
    private int activeTab = TAB_OVERVIEW;

    // Editable draft settings on Tab 1
    private boolean dEnabled;
    private boolean dBitStorage;
    private boolean dPalCount;
    private boolean dPalCopy;
    private boolean dDataLayer;
    private boolean dHeightmap;
    private boolean dWire;
    private boolean dHud;

    private int settingsScrollRow = 0;
    private int overviewScrollPx = 0;
    private int benchScrollPx = 0;

    private String toastMessage = null;
    private int toastColor = COL_EMERALD;
    private long toastUntilMs = 0L;

    private Layout layout;
    private int headerButtonsLeftX;
    private final List<HoverTip> hoverTips = new ArrayList<>();

    private record HoverTip(int x, int y, int w, int h, String zh, String en) {
        boolean contains(int mx, int my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    private record ToggleSpec(String zh, String en, boolean state, Consumer<Boolean> setter, String tipZh, String tipEn) {
    }

    /** Pure layout geometry record verifiable directly in headless JUnit tests across all GUI sizes. */
    public record Layout(
            int panelX, int panelY, int panelW, int panelH,
            int contentX, int contentW,
            int headerTopY, int tabY, int tabH,
            int viewTop, int settingsBottom, int viewBottomNoStatus,
            int statusY, int statusH,
            int footY, int footH,
            int resetX, int resetW, int saveX, int saveW, int doneX, int doneW,
            int overviewBenchX, int overviewBenchW,
            int rowStep, int visibleRows, int maxScrollRow,
            int gridW, int colGap, int colW,
            int scrollX, int scrollW, int scrollUpY, int scrollDownY, int scrollBtnH,
            int benchRunY, int benchRunH, int benchRunW, int benchViewTop) {
    }

    public static Layout computeLayout(int screenW, int screenH) {
        int panelW = Math.min(screenW, Math.min(Math.max(240, screenW - 12), 520));
        int panelH = Math.min(screenH, Math.min(Math.max(140, screenH - 12), 344));
        int panelX = Math.max(0, (screenW - panelW) / 2);
        int panelY = Math.max(0, (screenH - panelH) / 2);

        int contentX = panelX + 10;
        int contentW = Math.max(120, panelW - 20);
        int headerTopY = panelY + 6;
        int tabY = panelY + 27;
        int tabH = 18;
        int viewTop = panelY + 50;

        int footH = 20;
        int footY = panelY + panelH - footH - 5;
        int statusH = 14;
        int statusY = footY - statusH - 2;
        int settingsBottom = statusY - 3;
        int viewBottomNoStatus = footY - 4;

        int gap = 4;
        int avail = Math.max(60, contentW - gap * 2);
        int doneW = Math.min(76, Math.max(46, avail / 4 + 10));
        int resetW = Math.min(96, Math.max(54, (avail - doneW) * 45 / 100));
        int saveW = Math.min(114, Math.max(60, avail - doneW - resetW));
        int resetX = contentX;
        int saveX = resetX + resetW + gap;
        int doneX = contentX + contentW - doneW;

        int overviewBenchX = contentX;
        int overviewBenchW = Math.min(176, Math.max(80, contentW - doneW - 6));

        int rowStep = 22;
        int settingsViewH = Math.max(20, settingsBottom - viewTop);
        int visibleRows = Math.max(1, settingsViewH / rowStep);
        int maxScrollRow = Math.max(0, SETTINGS_ROWS - visibleRows);
        boolean needsScroll = maxScrollRow > 0;

        int scrollW = 16;
        int scrollX = contentX + contentW - scrollW;
        int gridW = needsScroll ? Math.max(80, contentW - scrollW - 4) : contentW;
        int colGap = 6;
        int colW = Math.max(36, (gridW - colGap) / 2);
        int scrollBtnH = settingsViewH >= 36 ? 16 : Math.max(10, (settingsViewH - 2) / 2);
        int scrollUpY = viewTop;
        int scrollDownY = Math.max(scrollUpY + scrollBtnH + 2, settingsBottom - scrollBtnH);

        int benchRunY = viewTop + 1;
        int benchRunH = 18;
        int benchRunW = Math.min(176, contentW);
        int benchViewTop = benchRunY + benchRunH + 3;

        return new Layout(
                panelX, panelY, panelW, panelH,
                contentX, contentW,
                headerTopY, tabY, tabH,
                viewTop, settingsBottom, viewBottomNoStatus,
                statusY, statusH,
                footY, footH,
                resetX, resetW, saveX, saveW, doneX, doneW,
                overviewBenchX, overviewBenchW,
                rowStep, visibleRows, maxScrollRow,
                gridW, colGap, colW,
                scrollX, scrollW, scrollUpY, scrollDownY, scrollBtnH,
                benchRunY, benchRunH, benchRunW, benchViewTop);
    }

    public RattleCoreScreen(Screen parent) {
        super(Component.literal("RattleCore Dashboard"));
        this.parent = parent;
        if (!languageInitialized) {
            languageInitialized = true;
            try {
                String lang = Minecraft.getInstance().options.languageCode;
                zhMode = lang != null && lang.toLowerCase(Locale.ROOT).startsWith("zh");
            } catch (Throwable ignored) {
                zhMode = true;
            }
        }
        loadDraftFromActive();
    }

    /** Reflective factory entry point for cross-mod partner switching. */
    public static Screen createScreen(Screen parent) {
        return new RattleCoreScreen(parent);
    }

    /** Returns the underlying non-dashboard parent screen for clean hotkey switching. */
    public Screen getParentScreen() {
        return this.parent;
    }

    private void loadDraftFromActive() {
        RattleConfig cfg = RattleConfig.get();
        this.dEnabled = cfg.enabled;
        this.dBitStorage = cfg.rawBitStorageUnpack;
        this.dPalCount = cfg.rawPalettedCount;
        this.dPalCopy = cfg.rawPalettedCopyFrom;
        this.dDataLayer = cfg.rawDataLayerCopy;
        this.dHeightmap = cfg.rawHeightmapPrime;
        this.dWire = cfg.rawWireCodec;
        this.dHud = cfg.enableDebugHud;
    }

    private String t(String zh, String en) {
        return zhMode ? zh : en;
    }

    @Override
    protected void init() {
        this.clearWidgets();
        this.hoverTips.clear();

        Layout l = computeLayout(this.width, this.height);
        this.layout = l;
        this.settingsScrollRow = Math.max(0, Math.min(this.settingsScrollRow, l.maxScrollRow()));
        this.overviewScrollPx = Math.max(0, Math.min(this.overviewScrollPx, maxOverviewScroll(l)));
        this.benchScrollPx = Math.max(0, Math.min(this.benchScrollPx, maxBenchScroll(l)));

        // Top-right header buttons: [中/EN] [⇄ OxideCore] [✕]
        int rightX = l.panelX() + l.panelW() - 8;
        int topY = l.headerTopY();

        rightX -= 20;
        this.addRenderableWidget(Button.builder(Component.literal("✕"), b -> this.onClose())
                .bounds(rightX, topY, 20, 18).build());

        if (isOxideCoreAvailable()) {
            int pW = l.panelW() < 360 ? 60 : 82;
            String pLabel = l.panelW() < 360 ? "⇄ Oxide" : "⇄ OxideCore";
            rightX -= (pW + 3);
            this.addRenderableWidget(Button.builder(Component.literal(pLabel), b -> openOxideCore())
                    .bounds(rightX, topY, pW, 18).build());
        }

        rightX -= 37;
        this.addRenderableWidget(Button.builder(Component.literal(zhMode ? "EN" : "中文"), b -> {
            zhMode = !zhMode;
            this.rebuildWidgets();
        }).bounds(rightX, topY, 34, 18).build());
        this.headerButtonsLeftX = rightX;

        // 3 Tab Buttons
        int tabGap = 4;
        int tabW = (l.contentW() - tabGap * 2) / 3;
        int tx = l.contentX();
        addTabButton(tx, l.tabY(), tabW, l.tabH(), TAB_OVERVIEW, t("总览与监控", "Overview"));
        addTabButton(tx + tabW + tabGap, l.tabY(), tabW, l.tabH(), TAB_SETTINGS, t("模块配置", "Settings"));
        addTabButton(tx + (tabW + tabGap) * 2, l.tabY(), l.contentW() - (tabW + tabGap) * 2, l.tabH(),
                TAB_BENCH, t("跑分与证明", "Bench & Proofs"));

        if (this.activeTab == TAB_SETTINGS) {
            initSettingsWidgets(l);
        } else if (this.activeTab == TAB_BENCH) {
            initBenchWidgets(l);
        } else {
            this.addRenderableWidget(Button.builder(
                    Component.literal(trimToWidth(t("▶ 本机对比基准", "▶ Live Benchmark"), l.overviewBenchW() - 8)),
                    b -> {
                        this.activeTab = TAB_BENCH;
                        this.rebuildWidgets();
                    }).bounds(l.overviewBenchX(), l.footY(), l.overviewBenchW(), l.footH()).build());
            this.addRenderableWidget(Button.builder(
                    Component.literal(t("完成", "Done")),
                    b -> this.onClose()).bounds(l.doneX(), l.footY(), l.doneW(), l.footH()).build());
        }
    }

    private void addTabButton(int x, int y, int w, int h, int tabIdx, String label) {
        String text = (this.activeTab == tabIdx ? "▸ " : "") + label;
        Button btn = Button.builder(Component.literal(trimToWidth(text, w - 6)), b -> {
            this.activeTab = tabIdx;
            this.rebuildWidgets();
        }).bounds(x, y, w, h).build();
        btn.active = (this.activeTab != tabIdx);
        this.addRenderableWidget(btn);
    }

    private ToggleSpec[][] buildSettingsRows() {
        return new ToggleSpec[][]{
                {
                        new ToggleSpec("总开关", "Master", this.dEnabled, v -> this.dEnabled = v,
                                "控制 RattleCore 全部原生加速开关（关闭后全部回退原版 Java）",
                                "Master toggle for all RattleCore native acceleration hooks"),
                        new ToggleSpec("F3 调试行", "F3 HUD", this.dHud, v -> this.dHud = v,
                                "在 F3 界面右侧显示 RattleCore 引擎状态与实时加速计数（即时生效）",
                                "Show live RattleCore engine status & counters on F3 overlay (instant)")
                },
                {
                        new ToggleSpec("位存储解包", "BitStorage", this.dBitStorage, v -> this.dBitStorage = v,
                                "加速 1–8 bit 区块存储批量解包与 getAll（即时生效）",
                                "Accelerates 1-8 bit chunk storage unpack & getAll (instant)"),
                        new ToggleSpec("调色板计数", "Pal. Count", this.dPalCount, v -> this.dPalCount = v,
                                "零分配 ThreadLocal 256 桶直方图统计区块方块分布（即时生效）",
                                "Zero-allocation ThreadLocal 256-bin histogram for PalettedContainer.count (instant)")
                },
                {
                        new ToggleSpec("调色板扩容", "CopyFrom", this.dPalCopy, v -> this.dPalCopy = v,
                                "区块方块种类增长扩容时使用 SIMD 批量解包重映射（即时生效）",
                                "SIMD bulk unpack & remap on PalettedContainer resize (instant)"),
                        new ToggleSpec("光照均匀压缩", "DataLayer", this.dDataLayer, v -> this.dDataLayer = v,
                                "检测纯色光照层直接压缩为单值存储；遇 Starlight/ScalableLux 自动避让",
                                "Compacts uniform 2048B light layers; auto-yields to Starlight/ScalableLux")
                },
                {
                        new ToggleSpec("高度图扫描", "Heightmap", this.dHeightmap, v -> this.dHeightmap = v,
                                "自顶向下 LUT 扫描非空区段（Linux 跑 Rattle PROVED）；遇 Lithium/C2ME 自动避让",
                                "Top-down LUT section scan (Rattle PROVED on Linux); auto-yields to Lithium/C2ME"),
                        new ToggleSpec("网络数组编解码", "Wire Codec", this.dWire, v -> this.dWire = v,
                                "FriendlyByteBuf 批量 LongArray 端序转换与 VarInt 编解码",
                                "Bulk FriendlyByteBuf LongArray bswap & VarInt codecs")
                }
        };
    }

    private void initSettingsWidgets(Layout l) {
        ToggleSpec[][] rows = buildSettingsRows();
        int endRow = Math.min(rows.length, this.settingsScrollRow + l.visibleRows());
        for (int rowIdx = this.settingsScrollRow; rowIdx < endRow; rowIdx++) {
            int wy = l.viewTop() + (rowIdx - this.settingsScrollRow) * l.rowStep();
            if (wy + 20 > l.settingsBottom()) {
                break;
            }
            addToggle(l.contentX(), wy, l.colW(), rows[rowIdx][0]);
            addToggle(l.contentX() + l.colW() + l.colGap(), wy, l.colW(), rows[rowIdx][1]);
        }

        if (l.maxScrollRow() > 0) {
            Button upBtn = Button.builder(Component.literal("▲"), b -> {
                if (this.settingsScrollRow > 0) {
                    this.settingsScrollRow--;
                    this.rebuildWidgets();
                }
            }).bounds(l.scrollX(), l.scrollUpY(), l.scrollW(), l.scrollBtnH()).build();
            upBtn.active = this.settingsScrollRow > 0;
            this.addRenderableWidget(upBtn);

            Button downBtn = Button.builder(Component.literal("▼"), b -> {
                if (this.settingsScrollRow < l.maxScrollRow()) {
                    this.settingsScrollRow++;
                    this.rebuildWidgets();
                }
            }).bounds(l.scrollX(), l.scrollDownY(), l.scrollW(), l.scrollBtnH()).build();
            downBtn.active = this.settingsScrollRow < l.maxScrollRow();
            this.addRenderableWidget(downBtn);
        }

        String resetLabel = l.resetW() < 90 ? t("默认", "Reset") : t("恢复默认", "Reset Defaults");
        this.addRenderableWidget(Button.builder(Component.literal(resetLabel), b -> {
            RattleConfig def = RattleConfig.defaults();
            applyAndSave(def, true);
        }).bounds(l.resetX(), l.footY(), l.resetW(), l.footH()).build());

        String saveLabel = l.saveW() < 94 ? t("保存", "Save") : t("保存并生效", "Save & Apply");
        this.addRenderableWidget(Button.builder(Component.literal(saveLabel), b -> {
            RattleConfig next = RattleConfig.of(
                    this.dEnabled, this.dBitStorage, this.dPalCount, this.dPalCopy,
                    this.dDataLayer, this.dHeightmap, this.dWire, this.dHud);
            applyAndSave(next, false);
        }).bounds(l.saveX(), l.footY(), l.saveW(), l.footH()).build());

        this.addRenderableWidget(Button.builder(Component.literal(t("完成", "Done")), b -> this.onClose())
                .bounds(l.doneX(), l.footY(), l.doneW(), l.footH()).build());
    }

    /** Shared Save / Reset persistence & feedback path so Reset never ignores disk failures or restarts. */
    private void applyAndSave(RattleConfig next, boolean isReset) {
        boolean ok = RattleConfig.save(next);
        if (isReset) {
            loadDraftFromActive();
        }
        boolean needsRestart = checkNeedsRestart(next);
        if (!ok && needsRestart) {
            showToast(t("⚠ 写入磁盘失败；新开项无法在重启后保留，仅已加载项本次生效",
                    "⚠ Disk write failed; restart-only hooks won't persist"), COL_ROSE);
        } else if (!ok) {
            showToast(t("⚠ 磁盘写入失败（原配置未受损），仅本次会话生效",
                    "⚠ Disk write failed (existing file preserved); session-only"), COL_AMBER);
        } else if (needsRestart) {
            showToast(isReset
                    ? t("✓ 已恢复默认并保存！新启用 Mixin 需重启游戏生效",
                        "✓ Reset & saved! Restart game to inject newly enabled Mixins")
                    : t("✓ 已保存！新启用 Mixin 需重启游戏生效",
                        "✓ Saved! Restart game to inject newly enabled Mixins"), COL_AMBER);
        } else {
            showToast(isReset
                    ? t("✓ 已恢复默认配置并即时生效", "✓ Reset to defaults & applied live")
                    : t("✓ 已原子保存至 config/rattlecore.properties 并即时生效",
                        "✓ Saved atomically to config/rattlecore.properties (live)"), COL_EMERALD);
        }
        this.rebuildWidgets();
    }

    private static boolean checkNeedsRestart(RattleConfig next) {
        RattleConfig boot = RattleConfig.getBootConfig();
        return (next.enableBitStorageUnpack && !boot.enableBitStorageUnpack)
                || (next.enablePalettedCount && !boot.enablePalettedCount)
                || (next.enablePalettedCopyFrom && !boot.enablePalettedCopyFrom)
                || (next.enableDataLayerCopy && !boot.enableDataLayerCopy)
                || (next.enableHeightmapPrime && !boot.enableHeightmapPrime)
                || (next.enableWireCodec && !boot.enableWireCodec)
                || (next.enableDebugHud && !boot.enableDebugHud);
    }

    private void addToggle(int x, int y, int w, ToggleSpec spec) {
        String badge = spec.state ? "§aON" : "§cOFF";
        String label = trimToWidth(t(spec.zh, spec.en), Math.max(24, w - 34));
        Button btn = Button.builder(Component.literal(label + ": " + badge), b -> {
            spec.setter.accept(!spec.state);
            this.rebuildWidgets();
        }).bounds(x, y, w, 20).build();
        this.addRenderableWidget(btn);
        this.hoverTips.add(new HoverTip(x, y, w, 20, spec.tipZh, spec.tipEn));
    }

    private void initBenchWidgets(Layout l) {
        boolean running = RattleBenchmarkRunner.isRunning();
        String label = running
                ? t("⏳ 本机 CPU 实测中...", "⏳ Running Benchmark...")
                : t("▶ 运行本机实时对比跑分", "▶ Run Live Benchmark");
        Button runBtn = Button.builder(Component.literal(trimToWidth(label, l.benchRunW() - 8)), b -> {
            RattleBenchmarkRunner.startAsync();
            this.rebuildWidgets();
        }).bounds(l.contentX(), l.benchRunY(), l.benchRunW(), l.benchRunH()).build();
        runBtn.active = !running;
        this.addRenderableWidget(runBtn);

        this.addRenderableWidget(Button.builder(Component.literal(t("完成", "Done")), b -> this.onClose())
                .bounds(l.doneX(), l.footY(), l.doneW(), l.footH()).build());
    }

    private void showToast(String msg, int color) {
        this.toastMessage = msg;
        this.toastColor = color;
        this.toastUntilMs = System.currentTimeMillis() + 6000L;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        Layout l = this.layout;
        if (l != null && scrollY != 0.0) {
            int dir = scrollY > 0 ? -1 : 1;
            if (this.activeTab == TAB_SETTINGS && l.maxScrollRow() > 0) {
                int next = Math.max(0, Math.min(l.maxScrollRow(), this.settingsScrollRow + dir));
                if (next != this.settingsScrollRow) {
                    this.settingsScrollRow = next;
                    this.rebuildWidgets();
                    return true;
                }
            } else if (this.activeTab == TAB_OVERVIEW) {
                int max = maxOverviewScroll(l);
                if (max > 0) {
                    this.overviewScrollPx = Math.max(0, Math.min(max, this.overviewScrollPx + dir * 18));
                    return true;
                }
            } else if (this.activeTab == TAB_BENCH) {
                int max = maxBenchScroll(l);
                if (max > 0) {
                    this.benchScrollPx = Math.max(0, Math.min(max, this.benchScrollPx + dir * 18));
                    return true;
                }
            }
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    private static int maxOverviewScroll(Layout l) {
        int viewH = Math.max(1, l.viewBottomNoStatus() - l.viewTop());
        return Math.max(0, OVERVIEW_CONTENT_HEIGHT - viewH);
    }

    private static int maxBenchScroll(Layout l) {
        int viewH = Math.max(1, l.viewBottomNoStatus() - l.benchViewTop());
        return Math.max(0, BENCH_CONTENT_HEIGHT - viewH);
    }

    @Override
    public void tick() {
        super.tick();
        sampleTelemetry();
        if (this.activeTab == TAB_BENCH && !RattleBenchmarkRunner.isRunning()) {
            for (var child : this.children()) {
                if (child instanceof Button b && !b.active && b.getMessage().getString().contains("⏳")) {
                    this.rebuildWidgets();
                    break;
                }
            }
        }
    }

    private static void sampleTelemetry() {
        long now = System.currentTimeMillis();
        if (now - lastSampleMs < 400L) {
            return;
        }
        long u = RattleNative.STAT_UNPACK_CALLS.get();
        long c = RattleNative.STAT_HISTOGRAM_CALLS.get();
        long cp = RattleNative.STAT_COPYFROM_CALLS.get();
        long hm = RattleNative.STAT_HEIGHTMAP_SECTIONS.get();
        long wi = RattleNative.STAT_WIRE_OPS.get();
        long dl = RattleNative.STAT_DATALAYER_COMPACT_CALLS.get() + RattleNative.STAT_DATALAYER_ZERO_CALLS.get();
        long total = u + c + cp + hm + wi + dl;

        if (lastTotalOps >= 0 && lastSampleMs > 0) {
            double dt = Math.max(0.1, (now - lastSampleMs) / 1000.0);
            rateUnpack = Math.max(0, (u - lastUnpack) / dt);
            rateCount = Math.max(0, (c - lastCount) / dt);
            rateCopy = Math.max(0, (cp - lastCopy) / dt);
            rateHm = Math.max(0, (hm - lastHm) / dt);
            rateWire = Math.max(0, (wi - lastWire) / dt);
            rateDl = Math.max(0, (dl - lastDl) / dt);
            double totalRate = Math.max(0, (total - lastTotalOps) / dt);
            System.arraycopy(SPARKLINE, 1, SPARKLINE, 0, SPARKLINE.length - 1);
            SPARKLINE[SPARKLINE.length - 1] = totalRate;
        }
        lastSampleMs = now;
        lastTotalOps = total;
        lastUnpack = u;
        lastCount = c;
        lastCopy = cp;
        lastHm = hm;
        lastWire = wi;
        lastDl = dl;
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(g, mouseX, mouseY, partialTick);
        Layout l = this.layout != null ? this.layout : computeLayout(this.width, this.height);

        g.fill(0, 0, this.width, this.height, COL_BACKDROP);
        g.fill(l.panelX(), l.panelY(), l.panelX() + l.panelW(), l.panelY() + l.panelH(), COL_PANEL);
        drawBorder(g, l.panelX(), l.panelY(), l.panelW(), l.panelH(), COL_BORDER);
        g.fill(l.panelX() + 1, l.panelY() + 1, l.panelX() + l.panelW() - 1, l.panelY() + 3, COL_ACCENT);

        RattleConfig cfg = RattleConfig.get();
        RattleConfig boot = RattleConfig.getBootConfig();
        boolean active = RattleNative.isAvailable() && hasAnyActiveHook(cfg, boot);
        int dotCol = active ? COL_EMERALD : COL_AMBER;
        int hx = l.contentX();
        int hy = l.panelY() + 10;
        ResourceLocation icon = getIconTexture();
        int titleStartX;
        if (icon != null) {
            g.blit(icon, hx, l.panelY() + 7, 0.0F, 0.0F, 14, 14, 14, 14);
            g.fill(hx + 17, hy + 2, hx + 22, hy + 7, dotCol);
            titleStartX = hx + 26;
        } else {
            g.fill(hx, hy + 2, hx + 6, hy + 8, dotCol);
            titleStartX = hx + 10;
        }
        int maxTitleW = Math.max(40, this.headerButtonsLeftX - titleStartX - 6);
        String headerLine = "RATTLECORE v1.0.0 · " + t("枫璇", "FengXuan") + " · " + shortBackendTag();
        g.drawString(this.font, trimToWidth(headerLine, maxTitleW), titleStartX, hy, COL_TEXT, true);

        g.fill(l.contentX(), l.panelY() + 47, l.contentX() + l.contentW(), l.panelY() + 48, COL_BORDER);

        if (this.activeTab == TAB_OVERVIEW) {
            g.enableScissor(l.panelX() + 4, l.viewTop(), l.panelX() + l.panelW() - 4, l.viewBottomNoStatus());
            renderOverview(g, l.contentX(), l.viewTop() - this.overviewScrollPx, l.contentW(), l);
            g.disableScissor();
        } else if (this.activeTab == TAB_SETTINGS) {
            renderSettingsChrome(g, l);
        } else {
            renderBenchHeaderStatus(g, l);
            g.enableScissor(l.panelX() + 4, l.benchViewTop(), l.panelX() + l.panelW() - 4, l.viewBottomNoStatus());
            renderBenchAndProofs(g, l.contentX(), l.benchViewTop() - this.benchScrollPx, l.contentW(), l);
            g.disableScissor();
        }
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        sampleTelemetry();
        super.render(g, mouseX, mouseY, partialTick);
        for (HoverTip tip : this.hoverTips) {
            if (tip.contains(mouseX, mouseY)) {
                g.renderTooltip(this.font, Component.literal(t(tip.zh, tip.en)), mouseX, mouseY);
                break;
            }
        }
    }

    private static boolean hasAnyActiveHook(RattleConfig cfg, RattleConfig boot) {
        if (!cfg.enabled) return false;
        return (cfg.enableBitStorageUnpack && boot.enableBitStorageUnpack)
                || (cfg.enablePalettedCount && boot.enablePalettedCount)
                || (cfg.enablePalettedCopyFrom && boot.enablePalettedCopyFrom)
                || (cfg.enableDataLayerCopy && boot.enableDataLayerCopy && !RattleMixinPlugin.isLightingReplacementDetected())
                || (cfg.enableHeightmapPrime && boot.enableHeightmapPrime && !RattleMixinPlugin.isHeightmapReplacementDetected())
                || (cfg.enableWireCodec && boot.enableWireCodec);
    }

    private void renderOverview(GuiGraphics g, int x, int y, int w, Layout l) {
        int stripH = 34;
        g.fill(x, y + 1, x + w, y + 1 + stripH, COL_CARD);
        drawBorder(g, x, y + 1, w, stripH, COL_BORDER);

        String engineLabel = t("原生引擎: ", "Engine: ") + RattleNative.getStatusSummary();
        g.drawString(this.font, trimToWidth(engineLabel, w - 14), x + 7, y + 6, COL_TEXT, false);

        int px = x + 7;
        int py = y + 19;
        String isaLabel = !RattleNative.isAvailable() ? "JAVA FALLBACK"
                : (RattleNative.hasAvx2() ? "AVX2+BMI2 ✓" : "SCALAR");
        int isaColor = (RattleNative.isAvailable() && RattleNative.hasAvx2()) ? COL_EMERALD : COL_AMBER;
        px = drawPill(g, px, py, isaLabel, isaColor, x + w - 6);
        px = drawPill(g, px + 3, py, "7 Crates · 45 PROVED · Axioms: none", COL_EMERALD, x + w - 6);
        drawPill(g, px + 3, py, "Alt+R", COL_DIM, x + w - 6);

        // 6 Live Telemetry Cards
        int gridY = y + 40;
        int gap = 5;
        int cardW = (w - gap * 2) / 3;
        int cardH = 36;

        drawMetricCard(g, x, gridY, cardW, cardH,
                t("区块位解包", "BitStorage"),
                RattleNative.STAT_UNPACK_CALLS.get(), rateUnpack, COL_ACCENT);
        drawMetricCard(g, x + cardW + gap, gridY, cardW, cardH,
                t("调色板扩容", "CopyFrom"),
                RattleNative.STAT_COPYFROM_CALLS.get(), rateCopy, COL_ACCENT);
        drawMetricCard(g, x + (cardW + gap) * 2, gridY, w - (cardW + gap) * 2, cardH,
                t("调色板直方图", "Pal. Count"),
                RattleNative.STAT_HISTOGRAM_CALLS.get(), rateCount, COL_ACCENT);

        int row2Y = gridY + cardH + gap;
        drawMetricCard(g, x, row2Y, cardW, cardH,
                t("高度图扫描", "Heightmap"),
                RattleNative.STAT_HEIGHTMAP_SECTIONS.get(), rateHm, COL_EMERALD);
        drawMetricCard(g, x + cardW + gap, row2Y, cardW, cardH,
                t("网络批量数组", "Wire Ops"),
                RattleNative.STAT_WIRE_OPS.get(), rateWire, COL_EMERALD);
        drawMetricCard(g, x + (cardW + gap) * 2, row2Y, w - (cardW + gap) * 2, cardH,
                t("光照压缩", "DataLayer"),
                RattleNative.STAT_DATALAYER_COMPACT_CALLS.get() + RattleNative.STAT_DATALAYER_ZERO_CALLS.get(),
                rateDl, COL_EMERALD);

        // Sparkline
        int chartY = row2Y + cardH + 6;
        int chartH = 54;
        g.fill(x, chartY, x + w, chartY + chartH, COL_CARD_ALT);
        drawBorder(g, x, chartY, w, chartH, COL_BORDER);

        double peak = 10.0;
        for (double v : SPARKLINE) {
            if (v > peak) peak = v;
        }
        double curRate = SPARKLINE[SPARKLINE.length - 1];
        g.drawString(this.font, t("实时内核吞吐 (ops/s)", "Live Throughput"),
                x + 7, chartY + 5, COL_MUTED, false);
        String peakStr = String.format(Locale.ROOT, t("当前 %.0f/s · 峰 %.0f/s", "Now %.0f/s · Pk %.0f/s"), curRate, peak);
        g.drawString(this.font, peakStr, x + w - 7 - this.font.width(peakStr), chartY + 5, COL_ACCENT, false);

        int plotX = x + 7;
        int plotY = chartY + 17;
        int plotW = w - 14;
        int plotH = chartH - 22;
        g.fill(plotX, plotY + plotH - 1, plotX + plotW, plotY + plotH, 0xFF1E293B);
        int bars = SPARKLINE.length;
        for (int i = 0; i < bars; i++) {
            int bx0 = plotX + (i * plotW) / bars;
            int bx1 = Math.max(bx0 + 1, plotX + ((i + 1) * plotW) / bars - 1);
            int bh = (int) Math.round((SPARKLINE[i] / peak) * (plotH - 2));
            if (bh > 0) {
                int col = (i >= bars - 4) ? COL_EMERALD : COL_ACCENT;
                g.fill(bx0, plotY + plotH - bh, bx1, plotY + plotH, col);
            }
        }

        // Accurate Ecosystem Coexistence Bar
        int ecoY = chartY + chartH + 6;
        RattleConfig cfg = RattleConfig.get();
        RattleConfig boot = RattleConfig.getBootConfig();
        boolean nativeOk = RattleNative.isAvailable();
        g.drawString(this.font, t("共存:", "Coexist:"), x, ecoY + 2, COL_MUTED, false);
        int ex = x + this.font.width(t("共存:", "Coexist:")) + 4;
        ex = drawFeaturePill(g, ex, ecoY, x + w,
                RattleMixinPlugin.isLightingReplacementDetected(), cfg.enableDataLayerCopy, boot.enableDataLayerCopy, nativeOk,
                t("光照:已避让", "Light:Yield"), t("光照:ON", "Light:ON"), t("光照:OFF", "Light:OFF"),
                t("光照:需重启", "Light:Restart"), t("光照:回退", "Light:Java"));
        ex = drawFeaturePill(g, ex + 3, ecoY, x + w,
                RattleMixinPlugin.isHeightmapReplacementDetected(), cfg.enableHeightmapPrime, boot.enableHeightmapPrime, nativeOk,
                t("高度图:避让", "HM:Yield"), t("高度图:ON", "HM:ON"), t("高度图:OFF", "HM:OFF"),
                t("高度图:需重启", "HM:Restart"), t("高度图:回退", "HM:Java"));
        if (isOxideCoreAvailable()) {
            ex = drawPill(g, ex + 3, ecoY, "OxideCore ✓", COL_ACCENT_DIM, x + w);
        }
        drawPill(g, ex + 3, ecoY, t("❖ 枫璇 · MITNC-1.1", "❖ FengXuan · MITNC-1.1"), COL_DIM, x + w);
    }

    private void renderSettingsChrome(GuiGraphics g, Layout l) {
        int rowsRendered = Math.min(SETTINGS_ROWS - this.settingsScrollRow, l.visibleRows());
        int rowsBottom = l.viewTop() + rowsRendered * l.rowStep();

        // Draw subtle info card ONLY when there is comfortable non-overlapping room above status bar
        int infoTop = rowsBottom + 6;
        int infoAvail = l.settingsBottom() - infoTop;
        if (infoAvail >= 38) {
            int infoH = Math.min(44, infoAvail);
            g.fill(l.contentX(), infoTop, l.contentX() + l.contentW(), infoTop + infoH, COL_CARD_ALT);
            drawBorder(g, l.contentX(), infoTop, l.contentW(), infoH, COL_BORDER);
            g.drawString(this.font, trimToWidth(
                    t("配置文件: config/rattlecore.properties · 原子写入，故障绝不截断旧配置",
                      "Config: config/rattlecore.properties · Atomic replace (never truncates on error)"),
                    l.contentW() - 14), l.contentX() + 7, infoTop + 6, COL_TEXT, false);
            g.drawString(this.font, trimToWidth(
                    t("快捷键: Alt+R 呼出 RattleCore · Alt+O 呼出 OxideCore · 悬停开关查看详情",
                      "Hotkeys: Alt+R RattleCore · Alt+O OxideCore · Hover any toggle for details"),
                    l.contentW() - 14), l.contentX() + 7, infoTop + 18, COL_ACCENT, false);
            if (infoH >= 40) {
                g.drawString(this.font, trimToWidth(
                        t("100% 保持原版方块、光照与网络协议语义，可安全加入任意服务器。",
                          "100% vanilla-exact blocks, lighting & wire protocol — safe on any server."),
                        l.contentW() - 14), l.contentX() + 7, infoTop + 30, COL_DIM, false);
            }
        }

        // Reserved ALWAYS-VISIBLE status / toast strip directly above footer
        g.fill(l.contentX(), l.statusY(), l.contentX() + l.contentW(), l.statusY() + l.statusH(), COL_CARD);
        drawBorder(g, l.contentX(), l.statusY(), l.contentW(), l.statusH(), COL_BORDER);

        String statusText;
        int statusCol;
        if (this.toastMessage != null && System.currentTimeMillis() < this.toastUntilMs) {
            statusText = this.toastMessage;
            statusCol = this.toastColor;
        } else if (checkNeedsRestart(RattleConfig.get())) {
            statusText = t("⚠ 存在新启用的 Mixin 开关，重启游戏后完全生效",
                    "⚠ Newly enabled Mixin hook(s) active after game restart");
            statusCol = COL_AMBER;
        } else if (l.maxScrollRow() > 0) {
            statusText = String.format(Locale.ROOT,
                    t("滚轮或右侧 ▲▼ 翻页 (%d/%d) · 修改后点击「保存并生效」",
                      "Scroll or ▲▼ (%d/%d) · Click Save & Apply to persist"),
                    this.settingsScrollRow + 1, l.maxScrollRow() + 1);
            statusCol = COL_MUTED;
        } else {
            statusText = t("修改开关后点击「保存并生效」 · 已加载模块即时生效",
                    "Toggle hooks and click Save & Apply · Loaded hooks apply live");
            statusCol = COL_MUTED;
        }
        g.drawString(this.font, trimToWidth(statusText, l.contentW() - 10),
                l.contentX() + 5, l.statusY() + 3, statusCol, false);
    }

    private void renderBenchHeaderStatus(GuiGraphics g, Layout l) {
        List<RattleBenchmarkRunner.Result> results = RattleBenchmarkRunner.getResults();
        boolean running = RattleBenchmarkRunner.isRunning();
        String err = RattleBenchmarkRunner.getError();

        int sx = l.contentX() + l.benchRunW() + 6;
        int availW = l.contentX() + l.contentW() - sx;
        if (availW < 30) {
            return;
        }
        int sy = l.benchRunY() + 5;
        if (running) {
            String st = String.format(Locale.ROOT, "[%d/%d] %s",
                    RattleBenchmarkRunner.getCompletedCount(), RattleBenchmarkRunner.TOTAL_TESTS,
                    RattleBenchmarkRunner.getCurrentStage());
            g.drawString(this.font, trimToWidth(st, availW), sx, sy, COL_AMBER, false);
        } else if (err != null) {
            g.drawString(this.font, trimToWidth("⚠ " + err, availW), sx, sy, COL_ROSE, false);
        } else if (!results.isEmpty()) {
            double geo = 1.0;
            boolean allOk = true;
            for (var r : results) {
                geo *= Math.max(0.01, r.speedup());
                allOk &= r.parityOk();
            }
            geo = Math.pow(geo, 1.0 / results.size());
            String summary = String.format(Locale.ROOT,
                    t("综合 %.2fx · %s", "Geo %.2fx · %s"),
                    geo, allOk ? t("6/6 逐位一致 ✓", "6/6 EXACT ✓") : "FAIL!");
            g.drawString(this.font, trimToWidth(summary, availW), sx, sy, allOk ? COL_EMERALD : COL_ROSE, true);
        } else {
            g.drawString(this.font, trimToWidth(t("点击左侧实测 Java vs Rattle/AVX2",
                    "Click left to benchmark Java vs Native"), availW), sx, sy, COL_MUTED, false);
        }
    }

    private void renderBenchAndProofs(GuiGraphics g, int x, int y, int w, Layout l) {
        List<RattleBenchmarkRunner.Result> results = RattleBenchmarkRunner.getResults();
        boolean running = RattleBenchmarkRunner.isRunning();

        int boxH = 102;
        g.fill(x, y, x + w, y + boxH, COL_CARD);
        drawBorder(g, x, y, w, boxH, COL_BORDER);

        if (results.isEmpty() && !running) {
            String hint = t("尚未运行跑分 — 支持 4b/8b 解包、高度图扫描、32KB 端序转换、VarInt 解码与光照扫描",
                    "No benchmark run yet — tests 4b/8b unpack, heightmap, 32KB bswap, VarInt & DataLayer");
            g.drawString(this.font, trimToWidth(hint, w - 14), x + 7, y + 46, COL_DIM, false);
        } else {
            int rowH = 16;
            int ry = y + 3;
            int nameMaxW = Math.min(148, w / 2 - 12);
            for (RattleBenchmarkRunner.Result r : results) {
                g.drawString(this.font, trimToWidth(t(r.labelZh(), r.labelEn()), nameMaxW), x + 6, ry + 4, COL_TEXT, false);

                int badgeW = 46;
                int badgeX = x + w - badgeW - 4;
                int barX = x + nameMaxW + 10;
                int timingRightX = badgeX - 4;
                String timing = String.format(Locale.ROOT, "%.0f→%.0fns", r.javaNs(), r.nativeNs());
                int timingW = this.font.width(timing);
                int barW = timingRightX - timingW - 6 - barX;
                if (barW >= 24) {
                    g.fill(barX, ry + 3, barX + barW, ry + 8, 0xFF334155);
                    int natW = Math.max(3, (int) Math.round(barW * Math.min(1.0, r.nativeNs() / Math.max(1.0, r.javaNs()))));
                    g.fill(barX, ry + 9, barX + natW, ry + 14, r.speedup() >= 1.5 ? COL_EMERALD : COL_ACCENT);
                }
                if (timingRightX - timingW > x + nameMaxW + 6) {
                    g.drawString(this.font, timing, timingRightX - timingW, ry + 4, COL_MUTED, false);
                }

                String mult = String.format(Locale.ROOT, "%.2fx%s", r.speedup(), r.parityOk() ? "✓" : "!");
                int badgeCol = r.speedup() >= 2.0 ? COL_EMERALD : (r.speedup() >= 1.0 ? COL_ACCENT : COL_AMBER);
                g.fill(badgeX, ry + 2, x + w - 4, ry + 14, (badgeCol & 0x00FFFFFF) | 0x33000000);
                g.drawString(this.font, mult, badgeX + 3, ry + 4, badgeCol, true);
                ry += rowH;
            }
        }

        // 7-Crate Formal Verification Matrix (all 7 crates always present; scrollable on tiny windows)
        int matY = y + boxH + 4;
        int matH = 104;
        g.fill(x, matY, x + w, matY + matH, COL_CARD_ALT);
        drawBorder(g, x, matY, w, matH, COL_BORDER);
        g.drawString(this.font, trimToWidth(
                t("Anthropic Rattle 形式化证明矩阵 (7 Crates · 45 #[total] · PROVED · Axioms: none)",
                  "Anthropic Rattle Proof Matrix (7 Crates · 45 #[total] · PROVED · Axioms: none)"),
                w - 14), x + 7, matY + 5, COL_ACCENT, false);

        int my = matY + 16;
        int col2 = x + Math.min(126, w * 30 / 100);
        int col3 = col2 + 24;
        int col4 = col3 + 96;
        for (String[] row : PROOF_MATRIX) {
            g.drawString(this.font, trimToWidth(row[0], col2 - x - 10), x + 7, my, COL_TEXT, false);
            g.drawString(this.font, row[1] + "k", col2, my, COL_ACCENT, false);
            g.drawString(this.font, trimToWidth("✓ " + row[2], Math.max(48, Math.min(92, x + w - col3 - 6))), col3, my, COL_EMERALD, false);
            if (x + w - col4 > 36) {
                g.drawString(this.font, trimToWidth(row[3], x + w - col4 - 6), col4, my, COL_MUTED, false);
            }
            my += 10;
        }
        String trust = t("注: 证明覆盖 Rattle 源码与 C 包装层；机器码/JNI 经差分测试与 Codex 审计验证。",
                "Note: Proofs cover Rattle source & C wrapper; machine code/JNI verified by parity & Codex audit.");
        g.drawString(this.font, trimToWidth(trust, w - 14), x + 7, matY + matH - 12, COL_DIM, false);
    }

    private int drawFeaturePill(
            GuiGraphics g, int x, int y, int maxRight,
            boolean yielded, boolean activeCfg, boolean bootCfg, boolean nativeOk,
            String yieldTxt, String onTxt, String offTxt, String restartTxt, String javaTxt) {
        if (yielded) return drawPill(g, x, y, yieldTxt, COL_AMBER, maxRight);
        if (!activeCfg) return drawPill(g, x, y, offTxt, COL_DIM, maxRight);
        if (!bootCfg) return drawPill(g, x, y, restartTxt, COL_AMBER, maxRight);
        if (!nativeOk) return drawPill(g, x, y, javaTxt, COL_AMBER, maxRight);
        return drawPill(g, x, y, onTxt, COL_EMERALD, maxRight);
    }

    private void drawMetricCard(GuiGraphics g, int x, int y, int w, int h, String title, long value, double rate, int accent) {
        g.fill(x, y, x + w, y + h, COL_CARD);
        drawBorder(g, x, y, w, h, COL_BORDER);
        g.fill(x + 1, y + 1, x + 3, y + h - 1, accent);
        g.drawString(this.font, trimToWidth(title, w - 10), x + 7, y + 5, COL_MUTED, false);
        String valStr = formatCount(value);
        g.drawString(this.font, valStr, x + 7, y + 17, COL_TEXT, true);
        if (rate >= 1.0 && w >= 88) {
            String rStr = "+" + formatCount((long) rate) + "/s";
            int rw = this.font.width(rStr);
            if (x + 10 + this.font.width(valStr) + rw < x + w - 4) {
                g.drawString(this.font, rStr, x + w - 5 - rw, y + 17, accent, false);
            }
        }
    }

    private int drawPill(GuiGraphics g, int x, int y, String text, int color, int maxRight) {
        int tw = this.font.width(text);
        int pw = tw + 8;
        if (x + pw > maxRight) {
            return x;
        }
        g.fill(x, y, x + pw, y + 11, (color & 0x00FFFFFF) | 0x28000000);
        g.drawString(this.font, text, x + 4, y + 2, color, false);
        return x + pw;
    }

    private static void drawBorder(GuiGraphics g, int x, int y, int w, int h, int color) {
        g.fill(x, y, x + w, y + 1, color);
        g.fill(x, y + h - 1, x + w, y + h, color);
        g.fill(x, y, x + 1, y + h, color);
        g.fill(x + w - 1, y, x + w, y + h, color);
    }

    private String trimToWidth(String s, int maxW) {
        if (s == null || maxW <= 12) return "";
        if (this.font == null) return s;
        if (this.font.width(s) <= maxW) return s;
        int ellW = this.font.width("...");
        if (maxW <= ellW) return "";
        return this.font.plainSubstrByWidth(s, maxW - ellW) + "...";
    }

    private static String shortBackendTag() {
        return switch (RattleNative.getBackendId()) {
            case RattleNative.BACKEND_LINUX_RATTLE -> "Linux Rattle PROVED";
            case RattleNative.BACKEND_WIN64_AVX2 -> "Win64 AVX2";
            case RattleNative.BACKEND_LINUX_AVX2 -> "Linux AVX2";
            case RattleNative.BACKEND_WIN64_SCALAR, RattleNative.BACKEND_LINUX_SCALAR -> "Native Scalar";
            default -> "Java Fallback";
        };
    }

    private static String formatCount(long v) {
        if (v >= 1_000_000_000L) return String.format(Locale.ROOT, "%.2fB", v / 1_000_000_000.0);
        if (v >= 1_000_000L) return String.format(Locale.ROOT, "%.2fM", v / 1_000_000.0);
        if (v >= 10_000L) return String.format(Locale.ROOT, "%.1fK", v / 1_000.0);
        return Long.toString(v);
    }

    private static Boolean oxideCorePresent;

    private static boolean isOxideCoreAvailable() {
        if (oxideCorePresent == null) {
            try {
                Class.forName("dev.oxidecore.client.OxideCoreScreen", false, RattleCoreScreen.class.getClassLoader());
                oxideCorePresent = true;
            } catch (Throwable ignored) {
                oxideCorePresent = false;
            }
        }
        return oxideCorePresent;
    }

    private void openOxideCore() {
        try {
            Class<?> cls = Class.forName("dev.oxidecore.client.OxideCoreScreen");
            Method m = cls.getMethod("createScreen", Screen.class);
            Screen next = (Screen) m.invoke(null, this.parent);
            if (next != null && this.minecraft != null) {
                this.minecraft.setScreen(next);
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onClose() {
        if (this.minecraft != null) {
            this.minecraft.setScreen(this.parent);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
