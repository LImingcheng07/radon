package dev.oxidecore.client;

import dev.oxidecore.OxideConfig;
import dev.oxidecore.OxideMixinPlugin;
import dev.oxidecore.OxideNative;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Interactive zero-dependency 3-tab Dashboard, Config & Live Benchmark Lab for OxideCore.
 *
 * <ul>
 *   <li>Tab 0: Live Telemetry Overview (Explosions, 0-ULP Worldgen Noise, Region/NBT I/O, Zlib, AES-NI),
 *       60-sample sparkline, and real-time mod coexistence badges (Sodium/Lithium/C2ME/Krypton)</li>
 *   <li>Tab 1: Live Settings + Compression Level Slider (hot-saves to {@code config/oxidecore.properties})</li>
 *   <li>Tab 2: Live Head-to-Head Benchmark Lab (10k TNT extrapolation, 0-ULP noise, Zlib, Gzip, AES-NI)</li>
 * </ul>
 */
public final class OxideCoreScreen extends Screen {
    private static final int TAB_OVERVIEW = 0;
    private static final int TAB_SETTINGS = 1;
    private static final int TAB_BENCH = 2;

    // Molten Rust Orange / Amber Theme
    private static final int COL_BACKDROP = 0xD00A0706;
    private static final int COL_PANEL = 0xEE161110;
    private static final int COL_CARD = 0xEE211815;
    private static final int COL_CARD_ALT = 0xEE1B1412;
    private static final int COL_BORDER = 0xFF473026;
    private static final int COL_ACCENT = 0xFFF97316;
    private static final int COL_AMBER = 0xFFF59E0B;
    private static final int COL_EMERALD = 0xFF10B981;
    private static final int COL_CYAN = 0xFF38BDF8;
    private static final int COL_ROSE = 0xFFF43F5E;
    private static final int COL_TEXT = 0xFFF8FAFC;
    private static final int COL_MUTED = 0xFFCDBCB4;
    private static final int COL_DIM = 0xFF8C7A72;

    private static boolean languageInitialized = false;
    private static boolean zhMode = true;
    private static final double[] SPARKLINE = new double[60];
    private static long lastSampleMs = 0L;
    private static long lastTotalOps = -1L;
    private static long lastExp = 0L, lastNoise = 0L, lastRegion = 0L, lastNbt = 0L, lastNet = 0L, lastAesKb = 0L;
    private static double rateExp = 0, rateNoise = 0, rateRegion = 0, rateNbt = 0, rateNet = 0, rateAesKb = 0;

    private final Screen parent;
    private int activeTab = TAB_OVERVIEW;

    // Editable draft settings on Tab 1
    private boolean dEnabled;
    private boolean dNetComp;
    private boolean dNetEnc;
    private boolean dRegion;
    private boolean dMipmap;
    private boolean dExplosion;
    private boolean dNoise;
    private boolean dNbtGzip;
    private boolean dHud;
    private int dCompLevel;

    private String toastMessage = null;
    private int toastColor = COL_EMERALD;
    private long toastUntilMs = 0L;

    private int panelX, panelY, panelW, panelH;
    private final List<HoverTip> hoverTips = new ArrayList<>();

    private record HoverTip(int x, int y, int w, int h, String zh, String en) {
        boolean contains(int mx, int my) {
            return mx >= x && mx < x + w && my >= y && my < y + h;
        }
    }

    public OxideCoreScreen(Screen parent) {
        super(Component.literal("OxideCore Dashboard"));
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
        return new OxideCoreScreen(parent);
    }

    /** Returns the underlying non-dashboard parent screen for clean hotkey switching. */
    public Screen getParentScreen() {
        return this.parent;
    }

    private void loadDraftFromActive() {
        OxideConfig cfg = OxideConfig.get();
        this.dEnabled = cfg.enabled;
        this.dNetComp = cfg.rawNetworkCompression;
        this.dNetEnc = cfg.rawNetworkEncryption;
        this.dRegion = cfg.rawRegionCompression;
        this.dMipmap = cfg.rawMipmapAcceleration;
        this.dExplosion = cfg.rawExplosionAcceleration;
        this.dNoise = cfg.rawNoiseAcceleration;
        this.dNbtGzip = cfg.rawNbtGzipAcceleration;
        this.dHud = cfg.enableDebugHud;
        this.dCompLevel = cfg.compressionLevel;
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

        // Top-right header buttons: [中/EN] [⇄ RattleCore] [✕]
        int rightX = this.panelX + this.panelW - 8;
        int topY = this.panelY + 7;

        rightX -= 22;
        this.addRenderableWidget(Button.builder(Component.literal("✕"), b -> this.onClose())
                .bounds(rightX, topY, 20, 18).build());

        if (isRattleCoreAvailable()) {
            rightX -= 88;
            this.addRenderableWidget(Button.builder(Component.literal("⇄ RattleCore"), b -> openRattleCore())
                    .bounds(rightX, topY, 84, 18).build());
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
        addTabButton(tx + (tabW + tabGap) * 2, tabY, tabW, TAB_BENCH, t("性能跑分实验室", "Benchmark Lab"));

        int contentY = this.panelY + 58;
        int contentW = this.panelW - 24;

        if (this.activeTab == TAB_SETTINGS) {
            initSettingsWidgets(tx, contentY, contentW);
        } else if (this.activeTab == TAB_BENCH) {
            initBenchWidgets(tx, contentY, contentW);
        } else {
            int footY = this.panelY + this.panelH - 28;
            this.addRenderableWidget(Button.builder(
                    Component.literal(t("▶ 打开 Rust 实时跑分实验室", "▶ Open Rust Benchmark Lab")),
                    b -> {
                        this.activeTab = TAB_BENCH;
                        this.rebuildWidgets();
                    }).bounds(tx, footY, 175, 20).build());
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
        int rowH = 24;
        int r0 = y + 18;

        addToggle(x, r0, colW,
                t("总开关", "Master Enabled"), this.dEnabled,
                v -> this.dEnabled = v,
                "控制 OxideCore 全部 Rust 原生加速总开关",
                "Master toggle for all OxideCore native Rust acceleration hooks");

        addToggle(x + colW + colGap, r0, colW,
                t("F3 调试信息行", "F3 Debug HUD"), this.dHud,
                v -> this.dHud = v,
                "在 F3 右侧显示 OxideCore 原生引擎状态与加速计数器（即时生效）",
                "Show OxideCore native engine & live telemetry line on F3 overlay (instant)");

        addToggle(x, r0 + rowH, colW,
                t("爆炸射线与暴露度", "Explosions (TNT)"), this.dExplosion,
                v -> this.dExplosion = v,
                "Rust 1352 射线 + 批量实体暴露度（1万TNT核心加速；遇 Lithium 自动避让）",
                "Rust 1,352-ray block raycast & batched exposure (auto-yields to Lithium)");

        addToggle(x + colW + colGap, r0 + rowH, colW,
                t("世界生成 0-ULP 噪声", "Worldgen Noise"), this.dNoise,
                v -> this.dNoise = v,
                "AVX2 4 路 f64 0-ULP 逐位一致世界生成噪声批处理（遇 C2ME/Noisium 自动避让）",
                "AVX2 4-wide f64 0-ULP worldgen noise batching (auto-yields to C2ME/Noisium)");

        addToggle(x, r0 + rowH * 2, colW,
                t("Anvil 区块存档压缩", "Region I/O (zlib)"), this.dRegion,
                v -> this.dRegion = v,
                "zlib-rs 单次原生压缩/解压 .mca 区块，16MiB 零中间拷贝流式溢出",
                "Single-shot zlib-rs Anvil .mca chunk compression/decompression");

        addToggle(x + colW + colGap, r0 + rowH * 2, colW,
                t("Gzip NBT 存档加速", "Gzip NBT I/O"), this.dNbtGzip,
                v -> this.dNbtGzip = v,
                "加速 level.dat / 玩家数据 / 结构文件 Gzip 压缩读取，故障绝不截断文件",
                "Accelerates level.dat, playerdata & structure Gzip NBT reads/writes");

        addToggle(x, r0 + rowH * 3, colW,
                t("联机网络 Zlib 压缩", "Net Compression"), this.dNetComp,
                v -> this.dNetComp = v,
                "零拷贝 Netty ByteBuf zlib-rs SIMD 压缩解压（遇 Krypton/FNP 自动避让）",
                "Zero-copy Netty ByteBuf zlib-rs compression (auto-yields to Krypton/FNP)");

        addToggle(x + colW + colGap, r0 + rowH * 3, colW,
                t("联机 AES-NI 加密", "Net AES-NI CFB8"), this.dNetEnc,
                v -> this.dNetEnc = v,
                "硬件 AES-NI 流水线 AES-128-CFB8 联机加解密（遇 Krypton/FNP 自动避让；开关需重启生效）",
                "Hardware AES-NI AES-128-CFB8 encryption (auto-yields to Krypton/FNP; restart required)");

        addToggle(x, r0 + rowH * 4, colW,
                t("离堆纹理 Mipmap", "RGBA Mipmaps"), this.dMipmap,
                v -> this.dMipmap = v,
                "AVX2 离堆透明扫描 + Gamma LUT 混色（遇 Sodium 自动避让）",
                "AVX2 off-heap alpha scan + Gamma LUT downsampling (auto-yields to Sodium)");

        // Compression level slider (1..9) in right slot of row 4
        double norm = (this.dCompLevel - 1) / 8.0;
        AbstractSliderButton slider = new AbstractSliderButton(
                x + colW + colGap, r0 + rowH * 4, colW, 20,
                Component.literal(compressionLabel(this.dCompLevel)), norm) {
            @Override
            protected void updateMessage() {
                this.setMessage(Component.literal(compressionLabel(OxideCoreScreen.this.dCompLevel)));
            }

            @Override
            protected void applyValue() {
                OxideCoreScreen.this.dCompLevel = 1 + (int) Math.round(this.value * 8.0);
                updateMessage();
            }
        };
        this.addRenderableWidget(slider);
        this.hoverTips.add(new HoverTip(
                x + colW + colGap, r0 + rowH * 4, colW, 20,
                "调整 Zlib / Gzip 原生压缩等级（1=最快存档，6=原版均衡，9=最小体积，即时生效）",
                "Adjust native Zlib / Gzip compression level (1=Fastest, 6=Balanced, 9=Smallest, live)"));

        int footY = this.panelY + this.panelH - 28;
        this.addRenderableWidget(Button.builder(Component.literal(t("恢复默认", "Reset Defaults")), b -> {
            OxideConfig def = OxideConfig.defaults();
            OxideConfig.save(def);
            loadDraftFromActive();
            showToast(t("✓ 已恢复默认配置并保存", "✓ Reset to defaults & saved"), COL_AMBER);
            this.rebuildWidgets();
        }).bounds(x, footY, 96, 20).build());

        this.addRenderableWidget(Button.builder(Component.literal(t("保存并生效", "Save & Apply")), b -> {
            OxideConfig next = OxideConfig.of(
                    this.dEnabled, this.dNetComp, this.dNetEnc, this.dRegion, this.dMipmap,
                    this.dExplosion, this.dNoise, this.dNbtGzip, this.dHud, this.dCompLevel);
            boolean ok = OxideConfig.save(next);
            boolean needsRestart = checkNeedsRestart(next);
            if (!ok) {
                showToast(t("⚠ 磁盘写入失败，仅本次会话生效", "⚠ Disk write failed; active for this session"), COL_AMBER);
            } else if (needsRestart) {
                showToast(t("✓ 已保存！新启用的 Mixin 需重启游戏注入", "✓ Saved! Restart game to inject newly enabled Mixins"), COL_AMBER);
            } else {
                showToast(t("✓ 配置已保存到 config/oxidecore.properties 并即时生效", "✓ Saved to config/oxidecore.properties (live)"), COL_EMERALD);
            }
            this.rebuildWidgets();
        }).bounds(x + 102, footY, 110, 20).build());

        this.addRenderableWidget(Button.builder(Component.literal(t("完成", "Done")), b -> this.onClose())
                .bounds(this.panelX + this.panelW - 88, footY, 76, 20).build());
    }

    private String compressionLabel(int lvl) {
        String tag;
        if (lvl <= 2) tag = t("极速", "Fast");
        else if (lvl <= 6) tag = t("均衡", "Balanced");
        else tag = t("高压缩", "Compact");
        return t("压缩等级: ", "Compression: ") + lvl + " (" + tag + ")";
    }

    private boolean checkNeedsRestart(OxideConfig next) {
        OxideConfig boot = OxideConfig.getBootConfig();
        return (next.enableNetworkCompression && !boot.enableNetworkCompression)
                || (next.enableNetworkEncryption != boot.enableNetworkEncryption)
                || (next.enableRegionCompression && !boot.enableRegionCompression)
                || (next.enableMipmapAcceleration && !boot.enableMipmapAcceleration)
                || (next.enableExplosionAcceleration && !boot.enableExplosionAcceleration)
                || (next.enableNoiseAcceleration && !boot.enableNoiseAcceleration)
                || (next.enableNbtGzipAcceleration && !boot.enableNbtGzipAcceleration)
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
        boolean running = OxideBenchmarkRunner.isRunning();
        String label = running
                ? t("⏳ 正在运行 Rust 实测对拍...", "⏳ Running Rust Benchmark...")
                : t("▶ 运行 Rust 实时对比跑分", "▶ Run Live Rust Benchmark");
        Button runBtn = Button.builder(Component.literal(label), b -> {
            OxideBenchmarkRunner.startAsync();
            this.rebuildWidgets();
        }).bounds(x, y + 2, 185, 20).build();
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
        if (this.activeTab == TAB_BENCH && !OxideBenchmarkRunner.isRunning()) {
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
        long exp = OxideNative.STAT_EXPLOSIONS_ACCEL.get() + OxideNative.STAT_EXPLOSION_EXPOSURES_ACCEL.get();
        long noise = OxideNative.STAT_NOISE_BATCH_POINTS.get();
        long region = OxideNative.STAT_REGION_DEFLATE_CALLS.get() + OxideNative.STAT_REGION_INFLATE_CALLS.get();
        long nbt = OxideNative.STAT_NBT_GZIP_OPS.get();
        long net = OxideNative.STAT_ZLIB_DEFLATE_CALLS.get() + OxideNative.STAT_ZLIB_INFLATE_CALLS.get();
        long aesKb = OxideNative.STAT_AES_BYTES.get() / 1024L;
        long total = exp + (noise / 16L) + region + nbt + net + aesKb;

        if (lastTotalOps >= 0 && lastSampleMs > 0) {
            double dt = Math.max(0.1, (now - lastSampleMs) / 1000.0);
            rateExp = Math.max(0, (exp - lastExp) / dt);
            rateNoise = Math.max(0, (noise - lastNoise) / dt);
            rateRegion = Math.max(0, (region - lastRegion) / dt);
            rateNbt = Math.max(0, (nbt - lastNbt) / dt);
            rateNet = Math.max(0, (net - lastNet) / dt);
            rateAesKb = Math.max(0, (aesKb - lastAesKb) / dt);
            double totalRate = Math.max(0, (total - lastTotalOps) / dt);
            System.arraycopy(SPARKLINE, 1, SPARKLINE, 0, SPARKLINE.length - 1);
            SPARKLINE[SPARKLINE.length - 1] = totalRate;
        }
        lastSampleMs = now;
        lastTotalOps = total;
        lastExp = exp;
        lastNoise = noise;
        lastRegion = region;
        lastNbt = nbt;
        lastNet = net;
        lastAesKb = aesKb;
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(g, mouseX, mouseY, partialTick);
        g.fill(0, 0, this.width, this.height, COL_BACKDROP);

        // Main panel + molten orange top stripe
        g.fill(this.panelX, this.panelY, this.panelX + this.panelW, this.panelY + this.panelH, COL_PANEL);
        drawBorder(g, this.panelX, this.panelY, this.panelW, this.panelH, COL_BORDER);
        g.fill(this.panelX + 1, this.panelY + 1, this.panelX + this.panelW - 1, this.panelY + 3, COL_ACCENT);

        boolean active = OxideNative.isAvailable() && OxideConfig.get().enabled;
        int dotCol = active ? COL_EMERALD : COL_AMBER;
        int hx = this.panelX + 12;
        int hy = this.panelY + 11;
        g.fill(hx, hy + 2, hx + 6, hy + 8, dotCol);
        g.drawString(this.font, "OXIDECORE", hx + 11, hy, COL_TEXT, true);
        int titleW = this.font.width("OXIDECORE");
        g.drawString(this.font, "v0.3.0", hx + 15 + titleW, hy, COL_ACCENT, false);
        String tag = OxideNative.isV02Available() ? "Rust SIMD v0.2+" : (OxideNative.isAvailable() ? "Rust Native" : "Fallback");
        g.drawString(this.font, "· " + tag, hx + 52 + titleW, hy, COL_MUTED, false);

        g.fill(this.panelX + 12, this.panelY + 55, this.panelX + this.panelW - 12, this.panelY + 56, COL_BORDER);

        int cx = this.panelX + 12;
        int cy = this.panelY + 58;
        int cw = this.panelW - 24;

        if (this.activeTab == TAB_OVERVIEW) {
            renderOverview(g, cx, cy, cw);
        } else if (this.activeTab == TAB_SETTINGS) {
            renderSettingsChrome(g, cx, cy, cw);
        } else {
            renderBenchmarkLab(g, cx, cy, cw);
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

    private void renderOverview(GuiGraphics g, int x, int y, int w) {
        int stripH = 34;
        g.fill(x, y + 2, x + w, y + 2 + stripH, COL_CARD);
        drawBorder(g, x, y + 2, w, stripH, COL_BORDER);

        String engineLabel = t("Rust 引擎: ", "Engine: ") + OxideNative.getStatusSummary();
        g.drawString(this.font, trimToWidth(engineLabel, w - 16), x + 8, y + 7, COL_TEXT, false);

        int px = x + 8;
        int py = y + 20;
        px = drawPill(g, px, py, OxideNative.isV02Available() ? "22 JNI EXPORTS ✓" : "BASIC",
                OxideNative.isV02Available() ? COL_EMERALD : COL_AMBER);
        px = drawPill(g, px + 4, py, "0-ULP AVX2 NOISE", COL_ACCENT);
        px = drawPill(g, px + 4, py, "AES-NI · ZLIB-RS", COL_AMBER);
        drawPill(g, px + 4, py, "Alt+O", COL_DIM);

        // 6 Live Telemetry Cards (2 rows x 3 cols)
        int gridY = y + 42;
        int gap = 6;
        int cardW = (w - gap * 2) / 3;
        int cardH = 38;

        String expVal = formatCount(OxideNative.STAT_EXPLOSIONS_ACCEL.get())
                + "/" + formatCount(OxideNative.STAT_EXPLOSION_EXPOSURES_ACCEL.get());
        drawMetricCard(g, x, gridY, cardW, cardH,
                t("爆炸 / 实体暴露", "Explosions / Exp"), expVal, rateExp, COL_ACCENT);

        drawMetricCard(g, x + cardW + gap, gridY, cardW, cardH,
                t("世界生成噪声点", "Worldgen Noise"),
                formatCount(OxideNative.STAT_NOISE_BATCH_POINTS.get()), rateNoise, COL_ACCENT);

        long regTotal = OxideNative.STAT_REGION_INFLATE_CALLS.get() + OxideNative.STAT_REGION_DEFLATE_CALLS.get();
        drawMetricCard(g, x + (cardW + gap) * 2, gridY, cardW, cardH,
                t("Anvil 区块压缩", "Region Chunks"),
                formatCount(regTotal), rateRegion, COL_AMBER);

        int row2Y = gridY + cardH + gap;
        drawMetricCard(g, x, row2Y, cardW, cardH,
                t("Gzip NBT 读写", "Gzip NBT Ops"),
                formatCount(OxideNative.STAT_NBT_GZIP_OPS.get()), rateNbt, COL_AMBER);

        long netTotal = OxideNative.STAT_ZLIB_INFLATE_CALLS.get() + OxideNative.STAT_ZLIB_DEFLATE_CALLS.get();
        drawMetricCard(g, x + cardW + gap, row2Y, cardW, cardH,
                t("联机 Zlib 封包", "Net Zlib Packets"),
                formatCount(netTotal), rateNet, COL_EMERALD);

        String aesVal = formatBytes(OxideNative.STAT_AES_BYTES.get());
        drawMetricCard(g, x + (cardW + gap) * 2, row2Y, cardW, cardH,
                t("AES-NI 加解密", "AES-NI Traffic"),
                aesVal, rateAesKb, COL_EMERALD);

        // Live 60-Sample Activity Sparkline
        int chartY = row2Y + cardH + 8;
        int chartH = 56;
        g.fill(x, chartY, x + w, chartY + chartH, COL_CARD_ALT);
        drawBorder(g, x, chartY, w, chartH, COL_BORDER);

        double peak = 10.0;
        for (double v : SPARKLINE) {
            if (v > peak) peak = v;
        }
        double cur = SPARKLINE[SPARKLINE.length - 1];
        g.drawString(this.font, t("实时 Rust 引擎吞吐波形", "Live Rust Engine Activity"),
                x + 8, chartY + 5, COL_MUTED, false);
        String pk = String.format(Locale.ROOT, t("当前 %.0f/s · 峰值 %.0f/s · Mipmap:%d",
                "Now %.0f/s · Peak %.0f/s · Mip:%d"), cur, peak, OxideNative.STAT_MIPMAP_LEVELS.get());
        g.drawString(this.font, pk, x + w - 8 - this.font.width(pk), chartY + 5, COL_ACCENT, false);

        int plotX = x + 8;
        int plotY = chartY + 18;
        int plotW = w - 16;
        int plotH = chartH - 24;
        g.fill(plotX, plotY + plotH - 1, plotX + plotW, plotY + plotH, 0xFF2B1D17);
        int bars = SPARKLINE.length;
        for (int i = 0; i < bars; i++) {
            int bx0 = plotX + (i * plotW) / bars;
            int bx1 = Math.max(bx0 + 1, plotX + ((i + 1) * plotW) / bars - 1);
            int bh = (int) Math.round((SPARKLINE[i] / peak) * (plotH - 2));
            if (bh > 0) {
                int col = (i >= bars - 4) ? COL_AMBER : COL_ACCENT;
                g.fill(bx0, plotY + plotH - bh, bx1, plotY + plotH, col);
            }
        }

        // Ecosystem Coexistence Matrix
        int ecoY = chartY + chartH + 7;
        g.drawString(this.font, t("智能共存:", "Coexist:"), x, ecoY + 2, COL_MUTED, false);
        int ex = x + this.font.width(t("智能共存:", "Coexist:")) + 5;
        ex = drawPill(g, ex, ecoY,
                OxideMixinPlugin.isSodiumDetected() ? t("Sodium:避让", "Sodium:Yield") : "Mipmap:ON",
                OxideMixinPlugin.isSodiumDetected() ? COL_AMBER : COL_EMERALD);
        ex = drawPill(g, ex + 3, ecoY,
                OxideMixinPlugin.isLithiumExplosionDetected() ? t("Lithium:避让", "Lithium:Yield") : "TNT:ON",
                OxideMixinPlugin.isLithiumExplosionDetected() ? COL_AMBER : COL_EMERALD);
        ex = drawPill(g, ex + 3, ecoY,
                OxideMixinPlugin.isNoiseConflictDetected() ? t("C2ME:避让", "C2ME:Yield") : "Noise:ON",
                OxideMixinPlugin.isNoiseConflictDetected() ? COL_AMBER : COL_EMERALD);
        ex = drawPill(g, ex + 3, ecoY,
                OxideMixinPlugin.isKryptonOrVelocityDetected() ? t("Krypton:避让", "Krypton:Yield") : "Net:ON",
                OxideMixinPlugin.isKryptonOrVelocityDetected() ? COL_AMBER : COL_EMERALD);
        if (isRattleCoreAvailable()) {
            drawPill(g, ex + 3, ecoY, "RattleCore ✓", COL_CYAN);
        }
    }

    private void renderSettingsChrome(GuiGraphics g, int x, int y, int w) {
        String note = t(
                "修改开关或压缩等级后按「保存并生效」。压缩等级与已加载模块立即生效，新开模块重启注入。",
                "Toggle hooks or compression level and click Save & Apply. Compression level & loaded hooks apply live.");
        g.drawString(this.font, trimToWidth(note, w), x, y + 4, COL_MUTED, false);

        int infoY = y + 144;
        g.fill(x, infoY, x + w, infoY + 42, COL_CARD_ALT);
        drawBorder(g, x, infoY, w, 42, COL_BORDER);
        g.drawString(this.font, t("配置文件: config/oxidecore.properties · 压缩等级实时生效",
                "Config: config/oxidecore.properties · Compression level updates live"),
                x + 8, infoY + 6, COL_TEXT, false);
        g.drawString(this.font, t("快捷键: Alt+O 呼出 OxideCore · Alt+R 呼出 RattleCore",
                "Hotkeys: Alt+O opens OxideCore · Alt+R opens RattleCore"),
                x + 8, infoY + 18, COL_ACCENT, false);
        g.drawString(this.font, t("零渲染侵入 · 完美兼容光影/材质包/Sodium/Lithium/C2ME/Krypton FNP",
                "Zero rendering hooks · Coexists cleanly with Shaders/Sodium/Lithium/C2ME/Krypton FNP"),
                x + 8, infoY + 30, COL_DIM, false);

        renderToast(g, x, infoY + 49);
    }

    private void renderBenchmarkLab(GuiGraphics g, int x, int y, int w) {
        List<OxideBenchmarkRunner.Result> results = OxideBenchmarkRunner.getResults();
        boolean running = OxideBenchmarkRunner.isRunning();
        String err = OxideBenchmarkRunner.getError();

        int sx = x + 192;
        int sy = y + 7;
        if (running) {
            String st = String.format(Locale.ROOT, "[%d/%d] %s",
                    OxideBenchmarkRunner.getCompletedCount(), OxideBenchmarkRunner.TOTAL_TESTS,
                    OxideBenchmarkRunner.getCurrentStage());
            g.drawString(this.font, trimToWidth(st, w - 194), sx, sy, COL_AMBER, false);
        } else if (err != null) {
            g.drawString(this.font, trimToWidth("⚠ " + err, w - 194), sx, sy, COL_ROSE, false);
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
                    geo, allOk ? t("全部逐位/0-ULP 一致 ✓", "ALL BIT/0-ULP EXACT ✓") : "PARITY MISMATCH");
            g.drawString(this.font, summary, sx, sy, allOk ? COL_EMERALD : COL_ROSE, true);
        } else {
            g.drawString(this.font, t("点击左侧按钮，在本机实测 Java vs Rust SIMD / AES-NI",
                    "Click left to benchmark Vanilla Java vs Rust SIMD / AES-NI live"), sx, sy, COL_MUTED, false);
        }

        int boxY = y + 26;
        int boxH = this.panelY + this.panelH - 34 - boxY;
        g.fill(x, boxY, x + w, boxY + boxH, COL_CARD);
        drawBorder(g, x, boxY, w, boxH, COL_BORDER);

        if (results.isEmpty() && !running) {
            g.drawString(this.font, t("即将实测 7 项核心 Rust 加速负载（均附带实时逐位/0-ULP 校验）：",
                    "Ready to benchmark 7 live Rust workloads (all verified bit-exact / 0-ULP):"),
                    x + 12, boxY + 26, COL_TEXT, false);
            g.drawString(this.font, t("• 1,352 射线 TNT 爆炸核心（附带 1 万颗 TNT 耗时换算）",
                    "• 1,352-ray TNT explosion core (with 10,000-TNT extrapolation)"),
                    x + 16, boxY + 46, COL_ACCENT, false);
            g.drawString(this.font, t("• 4,096 点 NormalNoise & 1,024 点 40-octave BlendedNoise（AVX2 0-ULP）",
                    "• 4,096-pt NormalNoise & 1,024-pt 40-octave BlendedNoise (AVX2 0-ULP)"),
                    x + 16, boxY + 62, COL_AMBER, false);
            g.drawString(this.font, t("• 64 KiB Zlib 压缩/解压、Gzip NBT 存档读取与 AES-128-CFB8 硬件解密",
                    "• 64 KiB Zlib deflate/inflate, Gzip NBT inflate & AES-128-CFB8 AES-NI"),
                    x + 16, boxY + 78, COL_EMERALD, false);
            g.drawString(this.font, t("跑分在后台线程执行，约 2–3 秒完成，不会卡顿画面。",
                    "Runs asynchronously (~2-3s) without blocking rendering."),
                    x + 12, boxY + 104, COL_DIM, false);
            return;
        }

        int rowH = Math.min(27, Math.max(20, (boxH - 12) / Math.max(1, TOTAL_ROWS_HINT)));
        int ry = boxY + 6;
        for (int i = 0; i < results.size(); i++) {
            OxideBenchmarkRunner.Result r = results.get(i);
            String name = trimToWidth(t(r.labelZh(), r.labelEn()), 155);
            g.drawString(this.font, name, x + 8, ry + 2, COL_TEXT, false);

            String detail = t(r.detailZh(), r.detailEn());
            g.drawString(this.font, detail, x + 8, ry + 12, COL_DIM, false);

            int barX = x + 168;
            int barW = w - 266;
            if (barW > 40) {
                g.fill(barX, ry + 4, barX + barW, ry + 10, 0xFF3F2E28);
                int natW = Math.max(3, (int) Math.round(barW * Math.min(1.0, r.nativeUs() / Math.max(0.1, r.javaUs()))));
                int barCol = r.speedup() >= 2.0 ? COL_ACCENT : COL_AMBER;
                g.fill(barX, ry + 12, barX + natW, ry + 18, barCol);
            }

            // Right-side speedup & parity badge
            String mult = String.format(Locale.ROOT, "%.2fx", r.speedup());
            int badgeCol = r.speedup() >= 2.0 ? COL_EMERALD : (r.speedup() >= 1.2 ? COL_ACCENT : COL_AMBER);
            g.fill(x + w - 92, ry + 3, x + w - 8, ry + 18, (badgeCol & 0x00FFFFFF) | 0x2E000000);
            g.drawString(this.font, mult, x + w - 88, ry + 7, badgeCol, true);
            String pTag = r.parityOk() ? (r.parityTag() + "✓") : "FAIL!";
            g.drawString(this.font, pTag, x + w - 10 - this.font.width(pTag), ry + 7,
                    r.parityOk() ? COL_EMERALD : COL_ROSE, false);

            ry += rowH;
        }
    }

    private static final int TOTAL_ROWS_HINT = 7;

    private void drawMetricCard(GuiGraphics g, int x, int y, int w, int h, String title, String value, double rate, int accent) {
        g.fill(x, y, x + w, y + h, COL_CARD);
        drawBorder(g, x, y, w, h, COL_BORDER);
        g.fill(x + 1, y + 1, x + 3, y + h - 1, accent);
        g.drawString(this.font, trimToWidth(title, w - 12), x + 8, y + 5, COL_MUTED, false);
        g.drawString(this.font, value, x + 8, y + 18, COL_TEXT, true);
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

    private static String formatCount(long v) {
        if (v >= 1_000_000_000L) return String.format(Locale.ROOT, "%.2fB", v / 1_000_000_000.0);
        if (v >= 1_000_000L) return String.format(Locale.ROOT, "%.2fM", v / 1_000_000.0);
        if (v >= 10_000L) return String.format(Locale.ROOT, "%.1fK", v / 1_000.0);
        return Long.toString(v);
    }

    private static String formatBytes(long bytes) {
        if (bytes >= (1L << 30)) return String.format(Locale.ROOT, "%.2f GB", bytes / (double) (1L << 30));
        if (bytes >= (1L << 20)) return String.format(Locale.ROOT, "%.1f MB", bytes / (double) (1L << 20));
        if (bytes >= 1024L) return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        return bytes + " B";
    }

    private static Boolean rattleCorePresent;

    private static boolean isRattleCoreAvailable() {
        if (rattleCorePresent == null) {
            try {
                Class.forName("dev.rattlecore.client.RattleCoreScreen", false, OxideCoreScreen.class.getClassLoader());
                rattleCorePresent = true;
            } catch (Throwable ignored) {
                rattleCorePresent = false;
            }
        }
        return rattleCorePresent;
    }

    private void openRattleCore() {
        try {
            Class<?> cls = Class.forName("dev.rattlecore.client.RattleCoreScreen");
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
