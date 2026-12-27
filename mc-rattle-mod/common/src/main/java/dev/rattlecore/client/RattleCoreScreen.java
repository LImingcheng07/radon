package dev.rattlecore.client;

import dev.rattlecore.RattleConfig;
import dev.rattlecore.RattleMixinPlugin;
import dev.rattlecore.RattleNative;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Interactive zero-dependency 3-tab Dashboard & Settings UI for RattleCore.
 *
 * <ul>
 *   <li>Tab 0: Live Telemetry Overview, CPU ISA badges, 60-sample activity sparkline, and mod coexistence status</li>
 *   <li>Tab 1: Live Settings & Config Editor (hot-saves to {@code config/rattlecore.properties})</li>
 *   <li>Tab 2: Real-time Head-to-Head Benchmark Lab (Java vs Native) & 7-Crate Formal Verification Matrix</li>
 * </ul>
 */
public final class RattleCoreScreen extends Screen {
    private static final int TAB_OVERVIEW = 0;
    private static final int TAB_SETTINGS = 1;
    private static final int TAB_BENCH = 2;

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
    private String toastMessage = null;
    private int toastColor = COL_EMERALD;
    private long toastUntilMs = 0L;

    // Cached layout bounds
    private int panelX, panelY, panelW, panelH;
    private final List<HoverTip> hoverTips = new ArrayList<>();

    private record HoverTip(int x, int y, int w, int h, String zh, String en) {
        boolean contains(int mx, int my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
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

        this.panelW = Math.min(this.width - 20, 520);
        this.panelH = Math.min(this.height - 20, 338);
        this.panelX = (this.width - this.panelW) / 2;
        this.panelY = (this.height - this.panelH) / 2;

        // Top-right header buttons: [中/EN] [⇄ OxideCore] [✕]
        int rightX = this.panelX + this.panelW - 8;
        int topY = this.panelY + 7;

        rightX -= 22;
        this.addRenderableWidget(Button.builder(Component.literal("✕"), b -> this.onClose())
                .bounds(rightX, topY, 20, 18).build());

        if (isOxideCoreAvailable()) {
            rightX -= 84;
            this.addRenderableWidget(Button.builder(Component.literal("⇄ OxideCore"), b -> openOxideCore())
                    .bounds(rightX, topY, 80, 18).build());
        }

        rightX -= 42;
        this.addRenderableWidget(Button.builder(Component.literal(zhMode ? "EN" : "中文"), b -> {
            zhMode = !zhMode;
            this.rebuildWidgets();
        }).bounds(rightX, topY, 38, 18).build());

        // 3 Tab Buttons
        int tabY = this.panelY + 32;
        int tabGap = 6;
        int tabW = (this.panelW - 24 - tabGap * 2) / 3;
        int tx = this.panelX + 12;
        addTabButton(tx, tabY, tabW, TAB_OVERVIEW, t("总览与监控", "Overview"));
        addTabButton(tx + tabW + tabGap, tabY, tabW, TAB_SETTINGS, t("模块配置", "Settings"));
        addTabButton(tx + (tabW + tabGap) * 2, tabY, tabW, TAB_BENCH, t("跑分与证明", "Benchmark & Proofs"));

        int contentY = this.panelY + 58;
        int contentW = this.panelW - 24;

        if (this.activeTab == TAB_SETTINGS) {
            initSettingsWidgets(tx, contentY, contentW);
        } else if (this.activeTab == TAB_BENCH) {
            initBenchWidgets(tx, contentY, contentW);
        } else {
            // Overview bottom bar: quick jump to Benchmark + Done
            int footY = this.panelY + this.panelH - 28;
            this.addRenderableWidget(Button.builder(
                    Component.literal(t("▶ 去跑本机对比基准", "▶ Open Live Benchmark")),
                    b -> {
                        this.activeTab = TAB_BENCH;
                        this.rebuildWidgets();
                    }).bounds(tx, footY, 155, 20).build());
            this.addRenderableWidget(Button.builder(
                    Component.literal(t("完成", "Done")),
                    b -> this.onClose()).bounds(this.panelX + this.panelW - 88, footY, 76, 20).build());
        }
    }

    private void addTabButton(int x, int y, int w, int tabIdx, String label) {
        String text = (this.activeTab == tabIdx ? "▸ " : "") + label;
        Button btn = Button.builder(Component.literal(text), b -> {
            this.activeTab = tabIdx;
            this.rebuildWidgets();
        }).bounds(x, y, w, 20).build();
        btn.active = (this.activeTab != tabIdx);
        this.addRenderableWidget(btn);
    }

    private void initSettingsWidgets(int x, int y, int w) {
        int colGap = 10;
        int colW = (w - colGap) / 2;
        int rowH = 26;
        int r0 = y + 22;

        addToggle(x, r0, colW,
                t("总开关", "Master Enabled"), this.dEnabled,
                v -> this.dEnabled = v,
                "控制 RattleCore 全部原生加速开关（关闭后全部回退原版 Java）",
                "Master toggle for all RattleCore native acceleration hooks");

        addToggle(x + colW + colGap, r0, colW,
                t("F3 调试信息行", "F3 Debug HUD"), this.dHud,
                v -> this.dHud = v,
                "在 F3 界面右侧显示 RattleCore 引擎状态与实时加速计数（即时生效）",
                "Show live RattleCore engine status & counters on F3 overlay (instant)");

        addToggle(x, r0 + rowH, colW,
                t("BitStorage 解包 / getAll", "BitStorage Unpack"), this.dBitStorage,
                v -> this.dBitStorage = v,
                "加速 1–8 bit 区块存储批量解包与遍历（即时生效，实测 5.7×–11.2×）",
                "Accelerates 1-8 bit chunk storage unpack & getAll (instant, 5.7x-11.2x)");

        addToggle(x + colW + colGap, r0 + rowH, colW,
                t("调色板计数 (count)", "Palette Count"), this.dPalCount,
                v -> this.dPalCount = v,
                "零分配 ThreadLocal 256 桶直方图统计区块方块分布（即时生效）",
                "Zero-allocation ThreadLocal 256-bin histogram for PalettedContainer.count (instant)");

        addToggle(x, r0 + rowH * 2, colW,
                t("调色板扩容 (copyFrom)", "Palette CopyFrom"), this.dPalCopy,
                v -> this.dPalCopy = v,
                "区块方块种类增长扩容时使用 SIMD 批量解包重映射（即时生效）",
                "SIMD bulk unpack & remap on PalettedContainer resize (instant)");

        addToggle(x + colW + colGap, r0 + rowH * 2, colW,
                t("光照层均匀压缩", "DataLayer Compact"), this.dDataLayer,
                v -> this.dDataLayer = v,
                "检测纯色光照层直接压缩为单值存储；遇 Starlight/ScalableLux 自动避让",
                "Compacts uniform 2048B light layers; auto-yields to Starlight/ScalableLux");

        addToggle(x, r0 + rowH * 3, colW,
                t("高度图扫描 (prime)", "Heightmap Priming"), this.dHeightmap,
                v -> this.dHeightmap = v,
                "自顶向下 LUT 扫描非空区段（Linux 跑 Rattle PROVED）；遇 Lithium/C2ME 自动避让",
                "Top-down LUT section scan (Rattle PROVED on Linux); auto-yields to Lithium/C2ME");

        addToggle(x + colW + colGap, r0 + rowH * 3, colW,
                t("网络数组批量编解码", "Wire Array Codecs"), this.dWire,
                v -> this.dWire = v,
                "FriendlyByteBuf 批量 LongArray 端序转换与 VarInt 编解码（实测 2×–13×）",
                "Bulk FriendlyByteBuf LongArray bswap & VarInt codecs (2x-13x)");

        int footY = this.panelY + this.panelH - 28;
        this.addRenderableWidget(Button.builder(Component.literal(t("恢复默认", "Reset Defaults")), b -> {
            RattleConfig def = RattleConfig.defaults();
            RattleConfig.save(def);
            loadDraftFromActive();
            showToast(t("✓ 已恢复默认配置并保存", "✓ Reset to defaults & saved"), COL_ACCENT);
            this.rebuildWidgets();
        }).bounds(x, footY, 96, 20).build());

        this.addRenderableWidget(Button.builder(Component.literal(t("保存并生效", "Save & Apply")), b -> {
            RattleConfig next = RattleConfig.of(
                    this.dEnabled, this.dBitStorage, this.dPalCount, this.dPalCopy,
                    this.dDataLayer, this.dHeightmap, this.dWire, this.dHud);
            boolean ok = RattleConfig.save(next);
            boolean needsRestart = checkNeedsRestart(next);
            if (!ok) {
                showToast(t("⚠ 磁盘写入失败，仅本次会话生效", "⚠ Disk write failed; active for this session"), COL_AMBER);
            } else if (needsRestart) {
                showToast(t("✓ 已保存！新启用的 Mixin 需重启游戏注入", "✓ Saved! Restart game to inject newly enabled Mixins"), COL_AMBER);
            } else {
                showToast(t("✓ 配置已保存到 config/rattlecore.properties 并即时生效", "✓ Saved to config/rattlecore.properties (live)"), COL_EMERALD);
            }
            this.rebuildWidgets();
        }).bounds(x + 102, footY, 110, 20).build());

        this.addRenderableWidget(Button.builder(Component.literal(t("完成", "Done")), b -> this.onClose())
                .bounds(this.panelX + this.panelW - 88, footY, 76, 20).build());
    }

    private boolean checkNeedsRestart(RattleConfig next) {
        RattleConfig boot = RattleConfig.getBootConfig();
        return (next.enableBitStorageUnpack && !boot.enableBitStorageUnpack)
                || (next.enablePalettedCount && !boot.enablePalettedCount)
                || (next.enablePalettedCopyFrom && !boot.enablePalettedCopyFrom)
                || (next.enableDataLayerCopy && !boot.enableDataLayerCopy)
                || (next.enableHeightmapPrime && !boot.enableHeightmapPrime)
                || (next.enableWireCodec && !boot.enableWireCodec)
                || (next.enableDebugHud && !boot.enableDebugHud);
    }

    private void addToggle(
            int x, int y, int w, String label, boolean state,
            java.util.function.Consumer<Boolean> setter, String tipZh, String tipEn) {
        String badge = state ? "§aON" : "§cOFF";
        Button btn = Button.builder(Component.literal(label + ": " + badge), b -> {
            setter.accept(!state);
            this.rebuildWidgets();
        }).bounds(x, y, w, 20).build();
        this.addRenderableWidget(btn);
        this.hoverTips.add(new HoverTip(x, y, w, 20, tipZh, tipEn));
    }

    private void initBenchWidgets(int x, int y, int w) {
        boolean running = RattleBenchmarkRunner.isRunning();
        String label = running
                ? t("⏳ 正在本机 CPU 实测中...", "⏳ Running Live Benchmark...")
                : t("▶ 运行本机实时对比跑分", "▶ Run Live CPU Benchmark");
        Button runBtn = Button.builder(Component.literal(label), b -> {
            RattleBenchmarkRunner.startAsync();
            this.rebuildWidgets();
        }).bounds(x, y + 2, 180, 20).build();
        runBtn.active = !running;
        this.addRenderableWidget(runBtn);

        int footY = this.panelY + this.panelH - 28;
        this.addRenderableWidget(Button.builder(Component.literal(t("完成", "Done")), b -> this.onClose())
                .bounds(this.panelX + this.panelW - 88, footY, 76, 20).build());
    }

    private void showToast(String msg, int color) {
        this.toastMessage = msg;
        this.toastColor = color;
        this.toastUntilMs = System.currentTimeMillis() + 4000L;
    }

    @Override
    public void tick() {
        super.tick();
        sampleTelemetry();
        // Refresh button active state automatically when async benchmark finishes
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
        // Dark translucent slate scrim
        g.fill(0, 0, this.width, this.height, COL_BACKDROP);

        // Main dashboard card + glowing top accent stripe
        g.fill(this.panelX, this.panelY, this.panelX + this.panelW, this.panelY + this.panelH, COL_PANEL);
        drawBorder(g, this.panelX, this.panelY, this.panelW, this.panelH, COL_BORDER);
        g.fill(this.panelX + 1, this.panelY + 1, this.panelX + this.panelW - 1, this.panelY + 3, COL_ACCENT);

        // Header title & live pulse dot
        boolean active = RattleNative.isAvailable() && RattleConfig.get().enabled;
        int dotCol = active ? COL_EMERALD : COL_AMBER;
        int hx = this.panelX + 12;
        int hy = this.panelY + 11;
        g.fill(hx, hy + 2, hx + 6, hy + 8, dotCol);
        g.drawString(this.font, "RATTLECORE", hx + 11, hy, COL_TEXT, true);
        int titleW = this.font.width("RATTLECORE");
        g.drawString(this.font, "v0.4.0", hx + 15 + titleW, hy, COL_ACCENT, false);
        String shortBackend = shortBackendTag();
        g.drawString(this.font, "· " + shortBackend, hx + 52 + titleW, hy, COL_MUTED, false);

        // Divider under tabs
        g.fill(this.panelX + 12, this.panelY + 55, this.panelX + this.panelW - 12, this.panelY + 56, COL_BORDER);

        int cx = this.panelX + 12;
        int cy = this.panelY + 58;
        int cw = this.panelW - 24;

        if (this.activeTab == TAB_OVERVIEW) {
            renderOverview(g, cx, cy, cw);
        } else if (this.activeTab == TAB_SETTINGS) {
            renderSettingsChrome(g, cx, cy, cw);
        } else {
            renderBenchAndProofs(g, cx, cy, cw);
        }
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        sampleTelemetry();
        super.render(g, mouseX, mouseY, partialTick);

        // Render hover tooltips on top of buttons
        for (HoverTip tip : this.hoverTips) {
            if (tip.contains(mouseX, mouseY)) {
                g.renderTooltip(this.font, Component.literal(t(tip.zh, tip.en)), mouseX, mouseY);
                break;
            }
        }
    }

    private void renderOverview(GuiGraphics g, int x, int y, int w) {
        // 1. Hardware & Verification Badge Strip
        int stripH = 34;
        g.fill(x, y + 2, x + w, y + 2 + stripH, COL_CARD);
        drawBorder(g, x, y + 2, w, stripH, COL_BORDER);

        String engineLabel = t("原生引擎: ", "Engine: ") + RattleNative.getStatusSummary();
        g.drawString(this.font, trimToWidth(engineLabel, w - 16), x + 8, y + 7, COL_TEXT, false);

        int px = x + 8;
        int py = y + 20;
        px = drawPill(g, px, py, RattleNative.hasAvx2() ? "AVX2+BMI2 ✓" : "SCALAR",
                RattleNative.hasAvx2() ? COL_EMERALD : COL_AMBER);
        px = drawPill(g, px + 4, py, "ZERO-COPY JNI", COL_ACCENT_DIM);
        px = drawPill(g, px + 4, py, "7 Crates · 45 PROVED · Axioms: none", COL_EMERALD);
        drawPill(g, px + 4, py, "Alt+R", COL_DIM);

        // 2. 6 Live Telemetry Cards (2 rows x 3 columns)
        int gridY = y + 42;
        int gap = 6;
        int cardW = (w - gap * 2) / 3;
        int cardH = 38;

        drawMetricCard(g, x, gridY, cardW, cardH,
                t("区块位解包", "BitStorage Unpack"),
                RattleNative.STAT_UNPACK_CALLS.get(), rateUnpack, COL_ACCENT);
        drawMetricCard(g, x + cardW + gap, gridY, cardW, cardH,
                t("调色板扩容", "Palette CopyFrom"),
                RattleNative.STAT_COPYFROM_CALLS.get(), rateCopy, COL_ACCENT);
        drawMetricCard(g, x + (cardW + gap) * 2, gridY, cardW, cardH,
                t("调色板直方图", "Palette Count"),
                RattleNative.STAT_HISTOGRAM_CALLS.get(), rateCount, COL_ACCENT);

        int row2Y = gridY + cardH + gap;
        drawMetricCard(g, x, row2Y, cardW, cardH,
                t("高度图区段扫描", "Heightmap Sections"),
                RattleNative.STAT_HEIGHTMAP_SECTIONS.get(), rateHm, COL_EMERALD);
        drawMetricCard(g, x + cardW + gap, row2Y, cardW, cardH,
                t("网络批量数组", "Wire Array Ops"),
                RattleNative.STAT_WIRE_OPS.get(), rateWire, COL_EMERALD);
        drawMetricCard(g, x + (cardW + gap) * 2, row2Y, cardW, cardH,
                t("光照均匀压缩", "DataLayer Ops"),
                RattleNative.STAT_DATALAYER_COMPACT_CALLS.get() + RattleNative.STAT_DATALAYER_ZERO_CALLS.get(),
                rateDl, COL_EMERALD);

        // 3. Live 60-Sample Activity Sparkline Chart
        int chartY = row2Y + cardH + 8;
        int chartH = 58;
        g.fill(x, chartY, x + w, chartY + chartH, COL_CARD_ALT);
        drawBorder(g, x, chartY, w, chartH, COL_BORDER);

        double peak = 10.0;
        for (double v : SPARKLINE) {
            if (v > peak) peak = v;
        }
        double curRate = SPARKLINE[SPARKLINE.length - 1];
        g.drawString(this.font, t("实时内核吞吐波形 (ops/s)", "Live Kernel Throughput (ops/s)"),
                x + 8, chartY + 5, COL_MUTED, false);
        String peakStr = String.format(Locale.ROOT, t("当前 %.0f/s · 峰值 %.0f/s", "Now %.0f/s · Peak %.0f/s"), curRate, peak);
        g.drawString(this.font, peakStr, x + w - 8 - this.font.width(peakStr), chartY + 5, COL_ACCENT, false);

        int plotX = x + 8;
        int plotY = chartY + 18;
        int plotW = w - 16;
        int plotH = chartH - 24;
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

        // 4. Ecosystem Coexistence Bar
        int ecoY = chartY + chartH + 7;
        g.drawString(this.font, t("生态共存:", "Coexistence:"), x, ecoY + 2, COL_MUTED, false);
        int ex = x + this.font.width(t("生态共存:", "Coexistence:")) + 6;
        boolean lightYield = RattleMixinPlugin.isLightingReplacementDetected();
        boolean hmYield = RattleMixinPlugin.isHeightmapReplacementDetected();
        ex = drawPill(g, ex, ecoY,
                lightYield ? t("光照引擎: 已自动避让", "Lighting: Yielded") : t("光照压缩: 运行中", "DataLayer: Active"),
                lightYield ? COL_AMBER : COL_EMERALD);
        ex = drawPill(g, ex + 4, ecoY,
                hmYield ? t("高度图: 已避让 Lithium/C2ME", "Heightmap: Yielded") : t("高度图: 运行中", "Heightmap: Active"),
                hmYield ? COL_AMBER : COL_EMERALD);
        drawPill(g, ex + 4, ecoY,
                isOxideCoreAvailable() ? t("搭档 OxideCore ✓", "OxideCore Partner ✓") : t("独立运行中", "Standalone"),
                COL_ACCENT_DIM);
    }

    private void renderSettingsChrome(GuiGraphics g, int x, int y, int w) {
        String note = t(
                "点击任意开关切换后按「保存并生效」。已加载的 Mixin 切换后立即生效，新开启项重启后生效。",
                "Toggle modules below and click Save & Apply. Loaded hooks apply live; newly enabled hooks load on restart.");
        g.drawString(this.font, trimToWidth(note, w), x, y + 6, COL_MUTED, false);

        int infoY = y + 136;
        g.fill(x, infoY, x + w, infoY + 46, COL_CARD_ALT);
        drawBorder(g, x, infoY, w, 46, COL_BORDER);
        g.drawString(this.font, t("配置文件路径: config/rattlecore.properties", "Config file: config/rattlecore.properties"),
                x + 8, infoY + 7, COL_TEXT, false);
        g.drawString(this.font, t("快捷键: 游戏内/主菜单按 Alt+R 快速呼出本面板 · Alt+O 呼出 OxideCore",
                "Hotkeys: Alt+R opens RattleCore anywhere · Alt+O opens OxideCore"),
                x + 8, infoY + 20, COL_ACCENT, false);
        g.drawString(this.font, t("全部加速路径 100% 保持原版方块、光照与网络协议行为，可安全加入任意服务器。",
                "100% vanilla-exact blocks, lighting & wire protocol — safe on any multiplayer server."),
                x + 8, infoY + 33, COL_DIM, false);

        renderToast(g, x, infoY + 54);
    }

    private void renderBenchAndProofs(GuiGraphics g, int x, int y, int w) {
        List<RattleBenchmarkRunner.Result> results = RattleBenchmarkRunner.getResults();
        boolean running = RattleBenchmarkRunner.isRunning();
        String err = RattleBenchmarkRunner.getError();

        // Status pill to the right of the Run button
        int sx = x + 188;
        int sy = y + 7;
        if (running) {
            String st = String.format(Locale.ROOT, "[%d/%d] %s",
                    RattleBenchmarkRunner.getCompletedCount(), RattleBenchmarkRunner.TOTAL_TESTS,
                    RattleBenchmarkRunner.getCurrentStage());
            g.drawString(this.font, trimToWidth(st, w - 190), sx, sy, COL_AMBER, false);
        } else if (err != null) {
            g.drawString(this.font, trimToWidth("⚠ " + err, w - 190), sx, sy, COL_ROSE, false);
        } else if (!results.isEmpty()) {
            double geo = 1.0;
            boolean allOk = true;
            for (var r : results) {
                geo *= Math.max(0.01, r.speedup());
                allOk &= r.parityOk();
            }
            geo = Math.pow(geo, 1.0 / results.size());
            String summary = String.format(Locale.ROOT,
                    t("综合加速 %.2fx · %s", "Geomean %.2fx · %s"),
                    geo, allOk ? t("6/6 逐位一致 ✓", "6/6 BIT-EXACT ✓") : "PARITY MISMATCH");
            g.drawString(this.font, summary, sx, sy, allOk ? COL_EMERALD : COL_ROSE, true);
        } else {
            g.drawString(this.font, t("点击左侧按钮，用你的本机 CPU 实测 Java vs Rattle/AVX2",
                    "Click left to benchmark Vanilla Java vs Native SIMD on your CPU"), sx, sy, COL_MUTED, false);
        }

        // Live Benchmark Comparison Bars
        int boxY = y + 26;
        int boxH = 102;
        g.fill(x, boxY, x + w, boxY + boxH, COL_CARD);
        drawBorder(g, x, boxY, w, boxH, COL_BORDER);

        if (results.isEmpty() && !running) {
            String hint = t("尚未运行跑分 — 支持 4b/8b 解包、高度图扫描、32KB 端序转换、VarInt 批量解码与光照扫描",
                    "No benchmark run yet — tests 4b/8b unpack, heightmap, 32KB bswap, VarInt decode & DataLayer");
            g.drawString(this.font, trimToWidth(hint, w - 16), x + 8, boxY + 46, COL_DIM, false);
        } else {
            int rowH = 16;
            int ry = boxY + 3;
            for (int i = 0; i < results.size(); i++) {
                RattleBenchmarkRunner.Result r = results.get(i);
                String name = trimToWidth(t(r.labelZh(), r.labelEn()), 150);
                g.drawString(this.font, name, x + 8, ry + 4, COL_TEXT, false);

                int barX = x + 162;
                int barW = w - 280;
                if (barW > 40) {
                    // Java baseline full bar (muted slate)
                    g.fill(barX, ry + 3, barX + barW, ry + 8, 0xFF334155);
                    // Native proportional bar (glowing cyan/emerald)
                    int natW = Math.max(3, (int) Math.round(barW * Math.min(1.0, r.nativeNs() / Math.max(1.0, r.javaNs()))));
                    g.fill(barX, ry + 9, barX + natW, ry + 14, r.speedup() >= 1.5 ? COL_EMERALD : COL_ACCENT);
                }

                String timing = String.format(Locale.ROOT, "%.0f→%.0fns", r.javaNs(), r.nativeNs());
                int txRight = x + w - 58;
                g.drawString(this.font, timing, txRight - this.font.width(timing) - 4, ry + 4, COL_MUTED, false);

                String mult = String.format(Locale.ROOT, "%.2fx", r.speedup());
                int badgeCol = r.speedup() >= 2.0 ? COL_EMERALD : (r.speedup() >= 1.0 ? COL_ACCENT : COL_AMBER);
                g.fill(x + w - 54, ry + 2, x + w - 6, ry + 14, (badgeCol & 0x00FFFFFF) | 0x33000000);
                g.drawString(this.font, mult + (r.parityOk() ? "✓" : "!"), x + w - 50, ry + 4, badgeCol, true);
                ry += rowH;
            }
        }

        // 7-Crate Formal Verification Matrix
        int matY = boxY + boxH + 4;
        int matH = this.panelY + this.panelH - 32 - matY;
        if (matH >= 52) {
            g.fill(x, matY, x + w, matY + matH, COL_CARD_ALT);
            drawBorder(g, x, matY, w, matH, COL_BORDER);
            g.drawString(this.font,
                    t("Anthropic Rattle 形式化证明矩阵 (7 Crates · 45 #[total] 内核 · PROVED · Axioms: none)",
                      "Anthropic Rattle Formal Proof Matrix (7 Crates · 45 #[total] Kernels · PROVED · Axioms: none)"),
                    x + 8, matY + 5, COL_ACCENT, false);

            int my = matY + 16;
            int col2 = x + 132;
            int col3 = x + 180;
            int col4 = x + 266;
            for (int i = 0; i < PROOF_MATRIX.length && my + 9 <= matY + matH - 12; i++) {
                String[] row = PROOF_MATRIX[i];
                g.drawString(this.font, row[0], x + 8, my, COL_TEXT, false);
                g.drawString(this.font, row[1] + "k", col2, my, COL_ACCENT, false);
                g.drawString(this.font, "doubt " + row[2], col3, my, COL_EMERALD, false);
                g.drawString(this.font, trimToWidth(row[3], x + w - col4 - 8), col4, my, COL_MUTED, false);
                my += 10;
            }
            String trust = t("注: 证明覆盖 Rattle 源码与 C 边界包装层；机器码/JNI 经差分测试与 Codex 审计验证。",
                    "Note: Proofs cover Rattle source & C wrapper; machine code/JNI verified by parity tests & Codex audit.");
            g.drawString(this.font, trimToWidth(trust, w - 16), x + 8, matY + matH - 11, COL_DIM, false);
        }
    }

    private void drawMetricCard(GuiGraphics g, int x, int y, int w, int h, String title, long value, double rate, int accent) {
        g.fill(x, y, x + w, y + h, COL_CARD);
        drawBorder(g, x, y, w, h, COL_BORDER);
        g.fill(x + 1, y + 1, x + 3, y + h - 1, accent);
        g.drawString(this.font, trimToWidth(title, w - 12), x + 8, y + 5, COL_MUTED, false);
        String valStr = formatCount(value);
        g.drawString(this.font, valStr, x + 8, y + 18, COL_TEXT, true);
        if (rate >= 1.0) {
            String rStr = "+" + formatCount((long) rate) + "/s";
            g.drawString(this.font, rStr, x + w - 6 - this.font.width(rStr), y + 18, accent, false);
        }
    }

    private int drawPill(GuiGraphics g, int x, int y, String text, int color) {
        int tw = this.font.width(text);
        int pw = tw + 8;
        if (x + pw > this.panelX + this.panelW - 14) {
            return x;
        }
        g.fill(x, y, x + pw, y + 11, (color & 0x00FFFFFF) | 0x28000000);
        g.drawString(this.font, text, x + 4, y + 2, color, false);
        return x + pw;
    }

    private void renderToast(GuiGraphics g, int x, int y) {
        if (this.toastMessage != null && System.currentTimeMillis() < this.toastUntilMs) {
            g.drawString(this.font, this.toastMessage, x, y, this.toastColor, true);
        }
    }

    private static void drawBorder(GuiGraphics g, int x, int y, int w, int h, int color) {
        g.fill(x, y, x + w, y + 1, color);
        g.fill(x, y + h - 1, x + w, y + h, color);
        g.fill(x, y, x + 1, y + h, color);
        g.fill(x + w - 1, y, x + w, y + h, color);
    }

    private String trimToWidth(String s, int maxW) {
        if (maxW <= 12) return "";
        if (this.font.width(s) <= maxW) return s;
        return this.font.plainSubstrByWidth(s, maxW - 8) + "...";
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
