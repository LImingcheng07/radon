package dev.oxidecore.client;

import com.mojang.blaze3d.platform.NativeImage;
import dev.oxidecore.OxideConfig;
import dev.oxidecore.OxideMixinPlugin;
import dev.oxidecore.OxideNative;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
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
 * Interactive zero-dependency 3-tab Dashboard, Config & Live Benchmark Lab for OxideCore.
 *
 * <ul>
 *   <li>Tab 0: Live Telemetry Overview (Explosions, 0-ULP Worldgen Noise, Region/NBT I/O, Zlib, AES-NI),
 *       60-sample sparkline, and real-time mod coexistence badges (Sodium/Lithium/C2ME/Krypton)</li>
 *   <li>Tab 1: Responsive scrollable Settings + Compression Level Slider with always-visible status/footer bars</li>
 *   <li>Tab 2: Live Head-to-Head Benchmark Lab (10k TNT exact-order raycast, 0-ULP noise, Zlib, Gzip, AES-NI)</li>
 * </ul>
 */
public final class OxideCoreScreen extends Screen {
    private static final int TAB_OVERVIEW = 0;
    private static final int TAB_SETTINGS = 1;
    private static final int TAB_BENCH = 2;
    public static final int SETTINGS_ROWS = 5;
    private static final int OVERVIEW_CONTENT_HEIGHT = 205;
    private static final int BENCH_CONTENT_HEIGHT = 186;
    private static ResourceLocation cachedIconTexture;
    private static boolean iconLoadAttempted;

    private static ResourceLocation getIconTexture() {
        if (!iconLoadAttempted) {
            iconLoadAttempted = true;
            try (InputStream in = OxideCoreScreen.class.getResourceAsStream("/assets/oxidecore/icon.png")) {
                if (in != null) {
                    NativeImage img = NativeImage.read(in);
                    DynamicTexture tex = null;
                    boolean registered = false;
                    try {
                        Minecraft mc = Minecraft.getInstance();
                        if (mc != null && mc.getTextureManager() != null) {
                            tex = new DynamicTexture(img);
                            cachedIconTexture = mc.getTextureManager().register("oxidecore_icon", tex);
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
        int overviewBenchW = Math.min(180, Math.max(80, contentW - doneW - 6));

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
        int benchRunW = Math.min(180, contentW);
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

        Layout l = computeLayout(this.width, this.height);
        this.layout = l;
        this.settingsScrollRow = Math.max(0, Math.min(this.settingsScrollRow, l.maxScrollRow()));
        this.overviewScrollPx = Math.max(0, Math.min(this.overviewScrollPx, maxOverviewScroll(l)));
        this.benchScrollPx = Math.max(0, Math.min(this.benchScrollPx, maxBenchScroll(l)));

        // Top-right header buttons: [中/EN] [⇄ RattleCore] [✕]
        int rightX = l.panelX() + l.panelW() - 8;
        int topY = l.headerTopY();

        rightX -= 20;
        this.addRenderableWidget(Button.builder(Component.literal("✕"), b -> this.onClose())
                .bounds(rightX, topY, 20, 18).build());

        if (isRattleCoreAvailable()) {
            int pW = l.panelW() < 360 ? 64 : 86;
            String pLabel = l.panelW() < 360 ? "⇄ Rattle" : "⇄ RattleCore";
            rightX -= (pW + 3);
            this.addRenderableWidget(Button.builder(Component.literal(pLabel), b -> openRattleCore())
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
                TAB_BENCH, t("性能跑分", "Benchmark Lab"));

        if (this.activeTab == TAB_SETTINGS) {
            initSettingsWidgets(l);
        } else if (this.activeTab == TAB_BENCH) {
            initBenchWidgets(l);
        } else {
            this.addRenderableWidget(Button.builder(
                    Component.literal(trimToWidth(t("▶ Rust 跑分实验室", "▶ Rust Benchmark Lab"), l.overviewBenchW() - 8)),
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

    private ToggleSpec[][] buildSettingsToggleRows() {
        return new ToggleSpec[][]{
                {
                        new ToggleSpec("总开关", "Master", this.dEnabled, v -> this.dEnabled = v,
                                "控制 OxideCore 全部 Rust 原生加速总开关",
                                "Master toggle for all OxideCore native Rust acceleration hooks"),
                        new ToggleSpec("F3 调试行", "F3 HUD", this.dHud, v -> this.dHud = v,
                                "在 F3 右侧显示 OxideCore 原生引擎状态与加速计数器（即时生效）",
                                "Show OxideCore native engine & live telemetry line on F3 overlay (instant)")
                },
                {
                        new ToggleSpec("爆炸射线", "Explosions", this.dExplosion, v -> this.dExplosion = v,
                                "Rust 1352 射线 + 批量实体暴露度（遇 Lithium 自动避让）",
                                "Rust 1,352-ray block raycast & batched exposure (auto-yields to Lithium)"),
                        new ToggleSpec("世界生成噪声", "Noise 0-ULP", this.dNoise, v -> this.dNoise = v,
                                "AVX2 4 路 f64 0-ULP 世界生成噪声批处理（遇 C2ME/Noisium 自动避让）",
                                "AVX2 4-wide f64 0-ULP worldgen noise batching (auto-yields to C2ME/Noisium)")
                },
                {
                        new ToggleSpec("Anvil 区块压缩", "Region Zlib", this.dRegion, v -> this.dRegion = v,
                                "zlib-rs 单次原生压缩/解压 .mca 区块，16MiB 零中间拷贝流式溢出",
                                "Single-shot zlib-rs Anvil .mca chunk compression/decompression"),
                        new ToggleSpec("Gzip NBT I/O", "Gzip NBT", this.dNbtGzip, v -> this.dNbtGzip = v,
                                "加速 level.dat / 玩家数据 / 结构文件 Gzip 压缩读取，故障绝不截断文件",
                                "Accelerates level.dat, playerdata & structure Gzip NBT reads/writes")
                },
                {
                        new ToggleSpec("联机 Zlib 压缩", "Net Zlib", this.dNetComp, v -> this.dNetComp = v,
                                "零拷贝 Netty ByteBuf zlib-rs 压缩解压（遇 Krypton/FNP 自动避让）",
                                "Zero-copy Netty ByteBuf zlib-rs compression (auto-yields to Krypton/FNP)"),
                        new ToggleSpec("联机 AES-NI", "Net AES-NI", this.dNetEnc, v -> this.dNetEnc = v,
                                "硬件 AES-NI 流水线 AES-128-CFB8 加解密（遇 Krypton/FNP 避让；开关需重启生效）",
                                "Hardware AES-NI AES-128-CFB8 encryption (auto-yields to Krypton/FNP; restart required)")
                },
                {
                        new ToggleSpec("离堆 Mipmap", "RGBA Mipmap", this.dMipmap, v -> this.dMipmap = v,
                                "离堆透明扫描 + Gamma LUT 混色（遇 Sodium 自动避让）",
                                "Off-heap alpha scan + Gamma LUT downsampling (auto-yields to Sodium)"),
                        null // Right slot of row 4 holds the Compression Level slider
                }
        };
    }

    private void initSettingsWidgets(Layout l) {
        ToggleSpec[][] rows = buildSettingsToggleRows();
        int endRow = Math.min(rows.length, this.settingsScrollRow + l.visibleRows());
        for (int rowIdx = this.settingsScrollRow; rowIdx < endRow; rowIdx++) {
            int wy = l.viewTop() + (rowIdx - this.settingsScrollRow) * l.rowStep();
            if (wy + 20 > l.settingsBottom()) {
                break;
            }
            addToggle(l.contentX(), wy, l.colW(), rows[rowIdx][0]);
            int rightColX = l.contentX() + l.colW() + l.colGap();
            if (rows[rowIdx][1] != null) {
                addToggle(rightColX, wy, l.colW(), rows[rowIdx][1]);
            } else {
                double norm = (this.dCompLevel - 1) / 8.0;
                AbstractSliderButton slider = new AbstractSliderButton(
                        rightColX, wy, l.colW(), 20,
                        Component.literal(compressionLabel(this.dCompLevel, l.colW())), norm) {
                    @Override
                    protected void updateMessage() {
                        this.setMessage(Component.literal(compressionLabel(OxideCoreScreen.this.dCompLevel, l.colW())));
                    }

                    @Override
                    protected void applyValue() {
                        OxideCoreScreen.this.dCompLevel = 1 + (int) Math.round(this.value * 8.0);
                        updateMessage();
                    }
                };
                this.addRenderableWidget(slider);
                this.hoverTips.add(new HoverTip(
                        rightColX, wy, l.colW(), 20,
                        "调整 Zlib / Gzip 原生压缩等级（1=最快存档，6=原版均衡，9=最小体积，即时生效）",
                        "Adjust native Zlib / Gzip compression level (1=Fastest, 6=Balanced, 9=Smallest, live)"));
            }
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
            OxideConfig def = OxideConfig.defaults();
            applyAndSave(def, true);
        }).bounds(l.resetX(), l.footY(), l.resetW(), l.footH()).build());

        String saveLabel = l.saveW() < 94 ? t("保存", "Save") : t("保存并生效", "Save & Apply");
        this.addRenderableWidget(Button.builder(Component.literal(saveLabel), b -> {
            OxideConfig next = OxideConfig.of(
                    this.dEnabled, this.dNetComp, this.dNetEnc, this.dRegion, this.dMipmap,
                    this.dExplosion, this.dNoise, this.dNbtGzip, this.dHud, this.dCompLevel);
            applyAndSave(next, false);
        }).bounds(l.saveX(), l.footY(), l.saveW(), l.footH()).build());

        this.addRenderableWidget(Button.builder(Component.literal(t("完成", "Done")), b -> this.onClose())
                .bounds(l.doneX(), l.footY(), l.doneW(), l.footH()).build());
    }

    /** Shared Save / Reset persistence & feedback path so Reset never ignores disk failures or restarts. */
    private void applyAndSave(OxideConfig next, boolean isReset) {
        boolean ok = OxideConfig.save(next);
        if (isReset) {
            loadDraftFromActive();
        }
        boolean needsRestart = checkNeedsRestart(next);
        if (!ok && needsRestart) {
            showToast(t("⚠ 写入磁盘失败；新开/加密项无法重启保留，仅已加载项本次生效",
                    "⚠ Disk write failed; restart-only hooks won't persist"), COL_ROSE);
        } else if (!ok) {
            showToast(t("⚠ 磁盘写入失败（原配置未受损），仅本次会话生效",
                    "⚠ Disk write failed (existing file preserved); session-only"), COL_AMBER);
        } else if (needsRestart) {
            showToast(isReset
                    ? t("✓ 已恢复默认并保存！新启用/加密 Mixin 需重启游戏生效",
                        "✓ Reset & saved! Restart game for newly enabled / AES Mixins")
                    : t("✓ 已保存！新启用或 AES 加密开关需重启游戏生效",
                        "✓ Saved! Restart game to apply newly enabled / AES Mixins"), COL_AMBER);
        } else {
            showToast(isReset
                    ? t("✓ 已恢复默认配置并即时生效", "✓ Reset to defaults & applied live")
                    : t("✓ 已原子保存至 config/oxidecore.properties 并即时生效",
                        "✓ Saved atomically to config/oxidecore.properties (live)"), COL_EMERALD);
        }
        this.rebuildWidgets();
    }

    private String compressionLabel(int lvl, int w) {
        if (w < 135) {
            return t("压缩: ", "Lvl: ") + lvl;
        }
        String tag;
        if (lvl <= 2) tag = t("极速", "Fast");
        else if (lvl <= 6) tag = t("均衡", "Bal");
        else tag = t("高压缩", "Max");
        return t("压缩等级: ", "Comp: ") + lvl + " (" + tag + ")";
    }

    private static boolean checkNeedsRestart(OxideConfig next) {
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
        boolean running = OxideBenchmarkRunner.isRunning();
        String label = running
                ? t("⏳ Rust 实测对拍中...", "⏳ Running Benchmark...")
                : t("▶ 运行 Rust 实时对比跑分", "▶ Run Live Benchmark");
        Button runBtn = Button.builder(Component.literal(trimToWidth(label, l.benchRunW() - 8)), b -> {
            OxideBenchmarkRunner.startAsync();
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
        Layout l = this.layout != null ? this.layout : computeLayout(this.width, this.height);

        g.fill(0, 0, this.width, this.height, COL_BACKDROP);
        g.fill(l.panelX(), l.panelY(), l.panelX() + l.panelW(), l.panelY() + l.panelH(), COL_PANEL);
        drawBorder(g, l.panelX(), l.panelY(), l.panelW(), l.panelH(), COL_BORDER);
        g.fill(l.panelX() + 1, l.panelY() + 1, l.panelX() + l.panelW() - 1, l.panelY() + 3, COL_ACCENT);

        OxideConfig cfg = OxideConfig.get();
        OxideConfig boot = OxideConfig.getBootConfig();
        boolean active = OxideNative.isAvailable() && hasAnyActiveHook(cfg, boot);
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
        String tag = OxideNative.isV02Available() ? "Rust SIMD" : (OxideNative.isAvailable() ? "Rust Basic" : "Fallback");
        g.drawString(this.font, trimToWidth("OXIDECORE v1.0.0 · " + t("枫璇", "FengXuan") + " · " + tag, maxTitleW),
                titleStartX, hy, COL_TEXT, true);

        g.fill(l.contentX(), l.panelY() + 47, l.contentX() + l.contentW(), l.panelY() + 48, COL_BORDER);

        if (this.activeTab == TAB_OVERVIEW) {
            g.enableScissor(l.panelX() + 4, l.viewTop(), l.panelX() + l.panelW() - 4, l.viewBottomNoStatus());
            renderOverview(g, l.contentX(), l.viewTop() - this.overviewScrollPx, l.contentW());
            g.disableScissor();
        } else if (this.activeTab == TAB_SETTINGS) {
            renderSettingsChrome(g, l);
        } else {
            renderBenchHeaderStatus(g, l);
            g.enableScissor(l.panelX() + 4, l.benchViewTop(), l.panelX() + l.panelW() - 4, l.viewBottomNoStatus());
            renderBenchmarkLab(g, l.contentX(), l.benchViewTop() - this.benchScrollPx, l.contentW(),
                    Math.max(BENCH_CONTENT_HEIGHT, l.viewBottomNoStatus() - l.benchViewTop()));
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

    private static boolean hasAnyActiveHook(OxideConfig cfg, OxideConfig boot) {
        // Stateful AES-CFB8 remains active until restart when enabled at boot even if master is toggled off.
        if (boot.enableNetworkEncryption && !OxideMixinPlugin.isKryptonOrVelocityDetected()) {
            return true;
        }
        if (!cfg.enabled) {
            return false;
        }
        boolean v02 = OxideNative.isV02Available();
        return (cfg.enableNetworkCompression && boot.enableNetworkCompression && !OxideMixinPlugin.isKryptonOrVelocityDetected())
                || (cfg.enableRegionCompression && boot.enableRegionCompression)
                || (cfg.enableMipmapAcceleration && boot.enableMipmapAcceleration && !OxideMixinPlugin.isSodiumDetected())
                || (v02 && cfg.enableExplosionAcceleration && boot.enableExplosionAcceleration && !OxideMixinPlugin.isLithiumExplosionDetected())
                || (v02 && cfg.enableNoiseAcceleration && boot.enableNoiseAcceleration && !OxideMixinPlugin.isNoiseConflictDetected())
                || (v02 && cfg.enableNbtGzipAcceleration && boot.enableNbtGzipAcceleration);
    }

    private void renderOverview(GuiGraphics g, int x, int y, int w) {
        int stripH = 34;
        g.fill(x, y + 1, x + w, y + 1 + stripH, COL_CARD);
        drawBorder(g, x, y + 1, w, stripH, COL_BORDER);

        String summary = OxideNative.getStatusSummary();
        String engineLabel = t("Rust 引擎: ", "Engine: ") + summary;
        g.drawString(this.font, trimToWidth(engineLabel, w - 14), x + 7, y + 6, COL_TEXT, false);

        int px = x + 7;
        int py = y + 19;
        if (!OxideNative.isAvailable()) {
            px = drawPill(g, px, py, "JAVA FALLBACK", COL_AMBER, x + w - 6);
        } else {
            px = drawPill(g, px, py, OxideNative.isV02Available() ? "22 JNI EXPORTS ✓" : "BASIC JNI",
                    OxideNative.isV02Available() ? COL_EMERALD : COL_AMBER, x + w - 6);
            boolean hasAvx2 = summary.contains("AVX2");
            boolean hasAes = summary.contains("AES-NI");
            px = drawPill(g, px + 3, py, hasAvx2 ? "0-ULP AVX2" : "0-ULP SCALAR",
                    hasAvx2 ? COL_ACCENT : COL_AMBER, x + w - 6);
            px = drawPill(g, px + 3, py, hasAes ? "AES-NI · ZLIB-RS" : "ZLIB-RS",
                    hasAes ? COL_AMBER : COL_MUTED, x + w - 6);
        }
        drawPill(g, px + 3, py, "Alt+O", COL_DIM, x + w - 6);

        // 6 Live Telemetry Cards
        int gridY = y + 40;
        int gap = 5;
        int cardW = (w - gap * 2) / 3;
        int cardH = 36;

        String expVal = formatCount(OxideNative.STAT_EXPLOSIONS_ACCEL.get())
                + "/" + formatCount(OxideNative.STAT_EXPLOSION_EXPOSURES_ACCEL.get());
        drawMetricCard(g, x, gridY, cardW, cardH,
                t("爆炸 / 暴露度", "Explosions"), expVal, rateExp, COL_ACCENT);
        drawMetricCard(g, x + cardW + gap, gridY, cardW, cardH,
                t("世界生成噪声", "Noise Pts"),
                formatCount(OxideNative.STAT_NOISE_BATCH_POINTS.get()), rateNoise, COL_ACCENT);
        long regTotal = OxideNative.STAT_REGION_INFLATE_CALLS.get() + OxideNative.STAT_REGION_DEFLATE_CALLS.get();
        drawMetricCard(g, x + (cardW + gap) * 2, gridY, w - (cardW + gap) * 2, cardH,
                t("Anvil 区块", "Region I/O"),
                formatCount(regTotal), rateRegion, COL_AMBER);

        int row2Y = gridY + cardH + gap;
        drawMetricCard(g, x, row2Y, cardW, cardH,
                t("Gzip NBT", "Gzip NBT"),
                formatCount(OxideNative.STAT_NBT_GZIP_OPS.get()), rateNbt, COL_AMBER);
        long netTotal = OxideNative.STAT_ZLIB_INFLATE_CALLS.get() + OxideNative.STAT_ZLIB_DEFLATE_CALLS.get();
        drawMetricCard(g, x + cardW + gap, row2Y, cardW, cardH,
                t("联机 Zlib", "Net Zlib"),
                formatCount(netTotal), rateNet, COL_EMERALD);
        drawMetricCard(g, x + (cardW + gap) * 2, row2Y, w - (cardW + gap) * 2, cardH,
                t("AES 加解密", "AES Traffic"),
                formatBytes(OxideNative.STAT_AES_BYTES.get()), rateAesKb, COL_EMERALD);

        // Sparkline
        int chartY = row2Y + cardH + 6;
        int chartH = 54;
        g.fill(x, chartY, x + w, chartY + chartH, COL_CARD_ALT);
        drawBorder(g, x, chartY, w, chartH, COL_BORDER);

        double peak = 10.0;
        for (double v : SPARKLINE) {
            if (v > peak) peak = v;
        }
        double cur = SPARKLINE[SPARKLINE.length - 1];
        g.drawString(this.font, t("实时 Rust 吞吐", "Live Rust Activity"),
                x + 7, chartY + 5, COL_MUTED, false);
        String pk = String.format(Locale.ROOT, t("当前 %.0f/s · 峰 %.0f/s · Mip:%d",
                "Now %.0f/s · Pk %.0f/s · M:%d"), cur, peak, OxideNative.STAT_MIPMAP_LEVELS.get());
        g.drawString(this.font, pk, x + w - 7 - this.font.width(pk), chartY + 5, COL_ACCENT, false);

        int plotX = x + 7;
        int plotY = chartY + 17;
        int plotW = w - 14;
        int plotH = chartH - 22;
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

        // Accurate Ecosystem Coexistence Matrix
        int ecoY = chartY + chartH + 6;
        OxideConfig cfg = OxideConfig.get();
        OxideConfig boot = OxideConfig.getBootConfig();
        boolean nativeOk = OxideNative.isAvailable();
        boolean v02Ok = OxideNative.isV02Available();

        g.drawString(this.font, t("共存:", "Coexist:"), x, ecoY + 2, COL_MUTED, false);
        int ex = x + this.font.width(t("共存:", "Coexist:")) + 4;
        ex = drawFeaturePill(g, ex, ecoY, x + w,
                OxideMixinPlugin.isSodiumDetected(), cfg.enableMipmapAcceleration, boot.enableMipmapAcceleration, nativeOk,
                t("Sodium:避让", "Sodium:Yield"), "Mip:ON", "Mip:OFF", "Mip:Restart", "Mip:Java");
        ex = drawFeaturePill(g, ex + 3, ecoY, x + w,
                OxideMixinPlugin.isLithiumExplosionDetected(), cfg.enableExplosionAcceleration, boot.enableExplosionAcceleration, v02Ok,
                t("Lithium:避让", "Lith:Yield"), "TNT:ON", "TNT:OFF", "TNT:Restart", "TNT:Java");
        ex = drawFeaturePill(g, ex + 3, ecoY, x + w,
                OxideMixinPlugin.isNoiseConflictDetected(), cfg.enableNoiseAcceleration, boot.enableNoiseAcceleration, v02Ok,
                t("C2ME:避让", "C2ME:Yield"), "Noise:ON", "Noise:OFF", "Noise:Rst", "Noise:Java");
        boolean netActive = cfg.enableNetworkCompression || boot.enableNetworkEncryption;
        boolean netBoot = boot.enableNetworkCompression || boot.enableNetworkEncryption;
        ex = drawFeaturePill(g, ex + 3, ecoY, x + w,
                OxideMixinPlugin.isKryptonOrVelocityDetected(), netActive, netBoot, nativeOk,
                t("Krypton:避让", "Krypt:Yield"), "Net:ON", "Net:OFF", "Net:Rst", "Net:Java");
        if (isRattleCoreAvailable()) {
            ex = drawPill(g, ex + 3, ecoY, "Rattle ✓", COL_CYAN, x + w);
        }
        drawPill(g, ex + 3, ecoY, t("❖ 枫璇 · MITNC-1.1", "❖ FengXuan · MITNC-1.1"), COL_DIM, x + w);
    }

    private void renderSettingsChrome(GuiGraphics g, Layout l) {
        int rowsRendered = Math.min(SETTINGS_ROWS - this.settingsScrollRow, l.visibleRows());
        int rowsBottom = l.viewTop() + rowsRendered * l.rowStep();

        int infoTop = rowsBottom + 6;
        int infoAvail = l.settingsBottom() - infoTop;
        if (infoAvail >= 38) {
            int infoH = Math.min(44, infoAvail);
            g.fill(l.contentX(), infoTop, l.contentX() + l.contentW(), infoTop + infoH, COL_CARD_ALT);
            drawBorder(g, l.contentX(), infoTop, l.contentW(), infoH, COL_BORDER);
            g.drawString(this.font, trimToWidth(
                    t("配置文件: config/oxidecore.properties · 原子写入，压缩等级实时生效",
                      "Config: config/oxidecore.properties · Atomic replace · Compression updates live"),
                    l.contentW() - 14), l.contentX() + 7, infoTop + 6, COL_TEXT, false);
            g.drawString(this.font, trimToWidth(
                    t("快捷键: Alt+O OxideCore · Alt+R RattleCore · AES-NI 加密开关需重启生效",
                      "Hotkeys: Alt+O OxideCore · Alt+R RattleCore · AES-NI toggle requires restart"),
                    l.contentW() - 14), l.contentX() + 7, infoTop + 18, COL_ACCENT, false);
            if (infoH >= 40) {
                g.drawString(this.font, trimToWidth(
                        t("零渲染侵入 · 兼容光影/材质包/Sodium/Lithium/C2ME/Krypton FNP",
                          "Zero rendering hooks · Coexists with Shaders/Sodium/Lithium/C2ME/Krypton FNP"),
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
        } else if (checkNeedsRestart(OxideConfig.get())) {
            statusText = t("⚠ 存在新启用或 AES 加密开关变更，重启游戏后完全生效",
                    "⚠ Newly enabled or AES-NI hook change takes effect on restart");
            statusCol = COL_AMBER;
        } else if (l.maxScrollRow() > 0) {
            statusText = String.format(Locale.ROOT,
                    t("滚轮或右侧 ▲▼ 翻页 (%d/%d) · 修改后点击「保存并生效」",
                      "Scroll or ▲▼ (%d/%d) · Click Save & Apply to persist"),
                    this.settingsScrollRow + 1, l.maxScrollRow() + 1);
            statusCol = COL_MUTED;
        } else {
            statusText = t("修改开关或压缩等级后点击「保存并生效」",
                    "Toggle hooks or compression level and click Save & Apply");
            statusCol = COL_MUTED;
        }
        g.drawString(this.font, trimToWidth(statusText, l.contentW() - 10),
                l.contentX() + 5, l.statusY() + 3, statusCol, false);
    }

    private void renderBenchHeaderStatus(GuiGraphics g, Layout l) {
        List<OxideBenchmarkRunner.Result> results = OxideBenchmarkRunner.getResults();
        boolean running = OxideBenchmarkRunner.isRunning();
        String err = OxideBenchmarkRunner.getError();

        int sx = l.contentX() + l.benchRunW() + 6;
        int availW = l.contentX() + l.contentW() - sx;
        if (availW < 30) {
            return;
        }
        int sy = l.benchRunY() + 5;
        if (running) {
            String st = String.format(Locale.ROOT, "[%d/%d] %s",
                    OxideBenchmarkRunner.getCompletedCount(), OxideBenchmarkRunner.TOTAL_TESTS,
                    OxideBenchmarkRunner.getCurrentStage());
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
                    geo, allOk ? t("全部校验通过 ✓", "ALL VERIFIED ✓") : "FAIL!");
            g.drawString(this.font, trimToWidth(summary, availW), sx, sy, allOk ? COL_EMERALD : COL_ROSE, true);
        } else {
            g.drawString(this.font, trimToWidth(t("点击左侧实测 Java vs Rust SIMD / AES-NI",
                    "Click left to benchmark Java vs Rust SIMD"), availW), sx, sy, COL_MUTED, false);
        }
    }

    private void renderBenchmarkLab(GuiGraphics g, int x, int y, int w, int boxH) {
        List<OxideBenchmarkRunner.Result> results = OxideBenchmarkRunner.getResults();
        boolean running = OxideBenchmarkRunner.isRunning();

        g.fill(x, y, x + w, y + boxH, COL_CARD);
        drawBorder(g, x, y, w, boxH, COL_BORDER);

        if (results.isEmpty() && !running) {
            g.drawString(this.font, trimToWidth(t("即将实测 7 项核心 Rust 加速负载（附实时逐位/0-ULP/回环校验）：",
                    "Ready to benchmark 7 live Rust workloads (EXACT / 0-ULP / RT verified):"), w - 16),
                    x + 10, y + 18, COL_TEXT, false);
            g.drawString(this.font, trimToWidth(t("• 1,352 射线 TNT 爆炸核心（顺序逐格校验 + 1万TNT 耗时换算）",
                    "• 1,352-ray TNT explosion core (exact ordered parity + 10k TNT extrapolation)"), w - 20),
                    x + 14, y + 36, COL_ACCENT, false);
            g.drawString(this.font, trimToWidth(t("• 4,096 点 NormalNoise & 1,024 点 40-octave BlendedNoise (0-ULP)",
                    "• 4,096-pt NormalNoise & 1,024-pt 40-octave BlendedNoise (0-ULP)"), w - 20),
                    x + 14, y + 52, COL_AMBER, false);
            g.drawString(this.font, trimToWidth(t("• 64 KiB Zlib 压/解（Java Inflater 回环验证）、Gzip NBT 与 AES-128-CFB8",
                    "• 64 KiB Zlib (Java Inflater verified), Gzip NBT & AES-128-CFB8"), w - 20),
                    x + 14, y + 68, COL_EMERALD, false);
            g.drawString(this.font, trimToWidth(t("跑分在后台线程执行，约 2–3 秒完成，不会卡顿画面。",
                    "Runs asynchronously (~2-3s) without blocking rendering."), w - 16),
                    x + 10, y + 92, COL_DIM, false);
            return;
        }

        int rowH = 25;
        int ry = y + 5;
        int nameMaxW = Math.min(148, w / 2 - 14);
        int badgeW = 84;
        for (OxideBenchmarkRunner.Result r : results) {
            g.drawString(this.font, trimToWidth(t(r.labelZh(), r.labelEn()), nameMaxW), x + 7, ry + 2, COL_TEXT, false);
            g.drawString(this.font, trimToWidth(t(r.detailZh(), r.detailEn()), nameMaxW), x + 7, ry + 12, COL_DIM, false);

            int badgeX = x + w - badgeW - 6;
            int barX = x + nameMaxW + 12;
            int barW = badgeX - 8 - barX;
            if (barW >= 24) {
                g.fill(barX, ry + 4, barX + barW, ry + 10, 0xFF3F2E28);
                int natW = Math.max(3, (int) Math.round(barW * Math.min(1.0, r.nativeUs() / Math.max(0.1, r.javaUs()))));
                int barCol = r.speedup() >= 2.0 ? COL_ACCENT : COL_AMBER;
                g.fill(barX, ry + 12, barX + natW, ry + 18, barCol);
            }

            String mult = String.format(Locale.ROOT, "%.2fx", r.speedup());
            int badgeCol = r.speedup() >= 2.0 ? COL_EMERALD : (r.speedup() >= 1.2 ? COL_ACCENT : COL_AMBER);
            g.fill(badgeX, ry + 3, x + w - 6, ry + 18, (badgeCol & 0x00FFFFFF) | 0x2E000000);
            g.drawString(this.font, mult, badgeX + 4, ry + 7, badgeCol, true);
            String pTag = r.parityOk() ? (r.parityTag() + "✓") : "FAIL!";
            g.drawString(this.font, pTag, x + w - 9 - this.font.width(pTag), ry + 7,
                    r.parityOk() ? COL_EMERALD : COL_ROSE, false);

            ry += rowH;
        }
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

    private void drawMetricCard(GuiGraphics g, int x, int y, int w, int h, String title, String value, double rate, int accent) {
        g.fill(x, y, x + w, y + h, COL_CARD);
        drawBorder(g, x, y, w, h, COL_BORDER);
        g.fill(x + 1, y + 1, x + 3, y + h - 1, accent);
        g.drawString(this.font, trimToWidth(title, w - 10), x + 7, y + 5, COL_MUTED, false);
        g.drawString(this.font, value, x + 7, y + 17, COL_TEXT, true);
        if (rate >= 1.0 && w >= 88) {
            String rStr = "+" + formatCount((long) rate) + "/s";
            int rw = this.font.width(rStr);
            if (x + 10 + this.font.width(value) + rw < x + w - 4) {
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
