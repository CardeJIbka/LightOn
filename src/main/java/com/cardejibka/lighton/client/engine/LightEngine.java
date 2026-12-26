package com.cardejibka.lighton.client.engine;

import com.cardejibka.lighton.LightConfig;
import com.cardejibka.lighton.LightOn;
import com.cardejibka.lighton.item.FlashlightItem;
import com.cardejibka.lighton.item.LighterItem;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

@EventBusSubscriber(modid = LightOn.MODID, value = Dist.CLIENT)
public final class LightEngine {
    private static final RockFaces ROCKS = new RockFaces();
    private static final VoxelGrid GRID = new VoxelGrid();
    private static final SceneLights LIGHTS = new SceneLights();

    private static final Matrix4f viewProjection = new Matrix4f();
    private static final int SCALE = 2;
    private static final int UNITS = 14;

    private static final Matrix4f previousViewProjection = new Matrix4f();
    private static Vec3 previousCamera = Vec3.ZERO;
    private static boolean historyValid;
    private static float fogStart;
    private static float fogEnd;
    private static int fogShape;
    private static final float[] fogColor = new float[4];
    private static final boolean DARKNESS_MOD = ModList.get().isLoaded("hardcore_true_darkness");
    private static Pass present;
    private static boolean pending;
    private static boolean pendingPack;
    private static boolean renderedEarly;
    private static Vec3 previousLook = Vec3.ZERO;
    private static final float[] previousPos = new float[SceneLights.MAX_LIGHTS * 4];
    private static final float[] previousDir = new float[SceneLights.MAX_LIGHTS * 4];
    private static boolean broken;
    private static Pass light;
    private static Pass composite;
    private static Pass resolve;
    private static int vao;
    private static int framebuffer;
    private static int sceneTex;
    private static int depthTex;
    private static int voxelTex;
    private static int shapeTex;
    private static int bounceTex;
    private static final BounceLight BOUNCE = new BounceLight();
    private static final FarLight FAR = new FarLight();
    private static int lightTex;
    private static int airTex;
    private static int addedTex;
    private static int outputTex;
    private static final int[] history = new int[2];
    private static int frame;
    private static int width;
    private static int height;

    private static final GlScope STATE = new GlScope();
    private static final Matrix4f inverse = new Matrix4f();
    private static final float[] matrix = new float[16], prevMatrix = new float[16];
    private static final int[] BOTH = {GL30.GL_COLOR_ATTACHMENT0, GL30.GL_COLOR_ATTACHMENT1};
    private static final String[] NAMES = {"uScene", "uDepth", "uVoxels", "uLight", "uAir",
            "uAdded", "uHistory", "uShapes", "uBounce", "uFar", "uMobDepth", "uRockFaces", "uRockUV", "uAtlas"};
    private static ClientLevel world;
    private static boolean packBuffers, lastPack, lastStyle, idle = true, bounceValid, hadSeeds;
    private static int previousCount;
    private static long nextBounce;
    private static float reach;
    private static Object iris;
    private static Method irisInUse;
    private static boolean irisChecked;

    private LightEngine() {
    }

    public static boolean active() {
        return !broken;
    }

    public static void blockChanged(BlockPos pos) {
        if (!active()) return;
        GRID.changed(pos);
        ROCKS.changed(pos);
    }

    // При Hardcore True Darkness цвет модели нужен и для ванильной карты
    // света, и при её замене. Состояние фонаря не меняет цвет стоящего факела.
    static boolean darknessMaterials() {
        return DARKNESS_MOD && !lastPack && (lastStyle || LIGHTS.spot >= 0);
    }

    static boolean needsShadows() {
        if (!active()) return false;
        if (!idle && LIGHTS.lightCount > 0) return true;
        var player = Minecraft.getInstance().player;
        return player != null && (lit(player.getMainHandItem()) || lit(player.getOffhandItem()));
    }

    private static boolean lit(ItemStack item) {
        return item.getItem() instanceof FlashlightItem && FlashlightItem.isOn(item)
                || item.getItem() instanceof LighterItem && LighterItem.isLit(item)
                || LightConfig.vanillaLights() && LightColors.of(item) != null;
    }

    static boolean shaderPackInUse() {
        try {
            if (!irisChecked) {
                irisChecked = true;
                if (ModList.get().isLoaded("iris")) {
                    Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
                    iris = api.getMethod("getInstance").invoke(null);
                    irisInUse = api.getMethod("isShaderPackInUse");
                }
            }
            return irisInUse != null && (Boolean) irisInUse.invoke(iris);
        } catch (ReflectiveOperationException | LinkageError e) {
            irisInUse = null;
            return false;
        }
    }

    private static void reset(ClientLevel level) {
        world = level;
        GRID.reset();
        ROCKS.reset();
        FAR.reset();
        LIGHTS.reset();
        EntityShapes.reset();
        BOUNCE.reset();
        idle = true;
        pending = renderedEarly = historyValid = bounceValid = hadSeeds = false;
        nextBounce = 0;
    }

    private static void fail(Exception e) {
        broken = true;
        reset(null);
        LightOn.LOGGER.error("LightOn: движок света отключён, включён запасной свет", e);
    }

    private static boolean isLamp(ItemStack stack) {
        return stack.getItem() instanceof FlashlightItem
                || stack.getItem() instanceof LighterItem;
    }

    private static void updateGrid(ClientLevel level, Vec3 cam) {
        if (GRID.ready && !GRID.covers(level, cam)) {
            historyValid = bounceValid = false;
            BOUNCE.reset();
            nextBounce = 0;
        }
        if (GRID.tick(level, cam, LightConfig.vanillaLights())) {
            uploadVoxels();
        }
        if (!idle) ROCKS.update(GRID, cam);
    }

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (!active()) return;
        if (world != mc.level) reset(mc.level);
        if (world == null || mc.player == null) return;
        if (idle) {
            // Пока выключенный предмет в руках, заранее читаем ближайшие секции.
            // Затем не трогаем карту до перемещения или появления источника.
            var player = mc.player;
            if (!(isLamp(player.getMainHandItem()) || isLamp(player.getOffhandItem()))) return;
            Vec3 eye = mc.gameRenderer.getMainCamera().getPosition();
            if (GRID.covers(world, eye) && !GRID.warming) return;
        }
        try {
            Vec3 cam = mc.gameRenderer.getMainCamera().getPosition();
            updateGrid(world, cam);
            if (!idle && lastStyle) FAR.tick(world, cam);
        } catch (RuntimeException e) {
            fail(e);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onRender(RenderLevelStageEvent event) {
        if (!active()) return;
        if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_CUTOUT_BLOCKS) {
            renderedEarly = false;
            pending = false;
            fogStart = RenderSystem.getShaderFogStart();
            fogEnd = RenderSystem.getShaderFogEnd();
            fogShape = RenderSystem.getShaderFogShape().getIndex();
            System.arraycopy(RenderSystem.getShaderFogColor(), 0, fogColor, 0, 4);
            return;
        }
        var stage = event.getStage();
        boolean particles = stage == RenderLevelStageEvent.Stage.AFTER_PARTICLES;
        boolean weather = stage == RenderLevelStageEvent.Stage.AFTER_WEATHER;
        boolean end = stage == RenderLevelStageEvent.Stage.AFTER_LEVEL;
        if (!particles && !weather && !end) return;
        Minecraft mc = Minecraft.getInstance();
        if (world != mc.level) reset(mc.level);
        if (world == null || mc.player == null) return;
        if (renderedEarly) {
            // Сохраняем pending для обработчика LOWEST у Hardcore True Darkness.
            if (end) renderedEarly = false;
            return;
        }
        if (particles) viewProjection.set(event.getProjectionMatrix()).mul(event.getModelViewMatrix());
        if (!end) {
            // Fabulous сводит прозрачные слои полноэкранным проходом в main.
            // Освещаем непрозрачный мир до сведения, пока доступна исходная глубина.
            // draw() сам выбирает main, GlScope возвращает цель частиц/погоды.
            if (!Minecraft.useShaderTransparency() || shaderPackInUse()) return;
            if (weather) viewProjection.set(event.getProjectionMatrix()).mul(event.getModelViewMatrix());
            renderedEarly = true;
        }
        pending = false;
        Camera camera = event.getCamera();
        Vec3 cam = camera.getPosition();
        float pt = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        try {
            boolean vanilla = LightConfig.vanillaLights();
            // При экспериментальном режиме установленные источники сами могут включить рендер.
            if (vanilla && (idle || !GRID.covers(world, cam))) updateGrid(world, cam);
            LIGHTS.collect(world, camera, pt, GRID.emitters);
            if (!vanilla && LIGHTS.lightCount == 0) {
                if (!idle) {
                    BOUNCE.reset();
                    bounceValid = hadSeeds = historyValid = false;
                    nextBounce = 0;
                }
                idle = true;
                return;
            }
            boolean pack = shaderPackInUse();
            boolean style = vanilla && !pack;
            if (lastPack != pack || lastStyle != style || idle) {
                historyValid = false;
                if (style) FAR.tick(world, cam);
            }
            lastPack = pack;
            lastStyle = style;
            if (!vanilla && (idle || !GRID.covers(world, cam))) updateGrid(world, cam);
            if (idle || ROCKS.needsModels()) ROCKS.update(GRID, cam);
            idle = false;
            if (!GRID.ready || (LIGHTS.lightCount == 0 && !style)) {
                historyValid = false;
                return;
            }
            updateBounce();
            RenderTarget target = mc.getMainRenderTarget();
            if (target.width <= 0 || target.height <= 0) return;
            try (GlScope ignored = STATE.begin(UNITS, false)) {
                if (light == null) init();
                draw(mc, camera, pack, style);
            }
        } catch (RuntimeException | IOException e) {
            fail(e);
        }
    }

    private static final class Pass {
        final int id;
        private final Map<String, Integer> locations = new HashMap<>();

        Pass(int id) {
            this.id = id;
            GL20.glUseProgram(id);
            for (int i = 0; i < NAMES.length; i++) GL20.glUniform1i(at(NAMES[i]), i);
            GL20.glUniform1i(at("uScale"), SCALE);
        }

        int at(String name) {
            return locations.computeIfAbsent(name, n -> GL20.glGetUniformLocation(id, n));
        }
    }

    private static void draw(Minecraft mc, Camera camera, boolean pack, boolean style) throws IOException {
        RenderTarget target = mc.getMainRenderTarget();
        if (pack && resolve == null) resolve = link("resolve.fsh", "fragColor", "historyOut");
        resize(target.width, target.height, pack);
        MobShadows.render(LIGHTS, viewProjection);
        MobShadows.bind(10);
        ROCKS.bind();
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, target.frameBufferId);
        bind(0, sceneTex);
        GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 0, 0, width, height);
        bind(1, depthTex);
        GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, 0, 0, width, height);
        uploadShapes();
        bindVolume(2, voxelTex);
        bindVolume(8, bounceTex);
        bindVolume(9, FAR.texture());
        bind(7, shapeTex);
        bind(3, lightTex);
        bind(4, airTex);
        GL30.glBindVertexArray(vao);

        Vec3 cam = camera.getPosition();
        inverse.set(viewProjection).invert().get(matrix);
        reach = 0.0F;
        for (int i = 0; i < LIGHTS.lightCount * 4; i += 4) {
            float x = LIGHTS.pos[i], y = LIGHTS.pos[i + 1], z = LIGHTS.pos[i + 2];
            reach = Math.max(reach, (float) Math.sqrt(x * x + y * y + z * z) + LIGHTS.pos[i + 3] + 0.2F);
        }

        use(light, lightTex, airTex, (width + SCALE - 1) / SCALE, (height + SCALE - 1) / SCALE, cam);
        lighting(light, pack, cam, mc);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);

        if (pack || DARKNESS_MOD) {
            use(composite, pack ? addedTex : outputTex, 0, width, height, cam);
        } else {
            // Обычный режим: итог прямо в кадр, без третьего прохода и полноэкранного blit.
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, target.frameBufferId);
            GL11.glViewport(0, 0, width, height);
            prepare(composite, cam);
        }
        lighting(composite, pack, cam, mc);
        ROCKS.uniform(composite.at("uRockOrigin"), cam);
        // В промежуточном кадре для Darkness свободная альфа хранит долю
        // заменённого блочного света. У Iris там своя разметка материала.
        GL20.glUniform1i(composite.at("uUseMask"), DARKNESS_MOD && !pack ? 1 : 0);
        GL20.glUniform1f(composite.at("uFloor"), (float) (0.07D + 0.18D * mc.options.gamma().get()));
        GL20.glUniform1f(composite.at("uHasTable"), DarkLift.available ? 1.0F : 0.0F);
        GL20.glUniform1f(composite.at("uMinExposure"), DeepColor.active ? 0.008F : 0.035F);
        GL20.glUniform1f(composite.at("uHasBounce"), bounceValid ? 1.0F : 0.0F);
        GL20.glUniform1f(composite.at("uSkyFactor"), mc.level.getSkyDarken(1.0F));
        GL20.glUniform2f(composite.at("uFarLight"), 0.0F, mc.level.getBrightness(LightLayer.SKY, camera.getBlockPosition()));
        GL20.glUniform4fv(composite.at("uFogColor"), fogColor);
        GL20.glUniform3f(composite.at("uFog"), fogStart, fogEnd, fogShape);
        if (!pack && DarkLift.available) GL20.glUniform4fv(composite.at("uTable[0]"), DarkLift.table);
        GL20.glUniform1f(composite.at("uStyle"), style ? 1.0F : 0.0F);
        GL20.glUniform3f(composite.at("uFarShift"), wrap(cam.x, FarLight.SIZE), wrap(cam.y, FarLight.HEIGHT),
                wrap(cam.z, FarLight.SIZE));
        GL20.glUniform3f(composite.at("uBounceOrigin"), (float) (BOUNCE.origin.getX() - cam.x),
                (float) (BOUNCE.origin.getY() - cam.y), (float) (BOUNCE.origin.getZ() - cam.z));
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);

        if (pack) {
            frame ^= 1;
            bind(5, addedTex);
            bind(6, history[frame ^ 1]);
            resolve(camera, cam);
            if (!DARKNESS_MOD) {
                GL11.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0);
                GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, target.frameBufferId);
                GL30.glBlitFramebuffer(0, 0, width, height, 0, 0, width, height, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
            }
        }
        pending = DARKNESS_MOD;
        pendingPack = pack;
    }

    private static void lighting(Pass pass, boolean pack, Vec3 cam, Minecraft mc) {
        GL20.glUniform1f(pass.at("uPack"), pack ? 1.0F : 0.0F);
        GL20.glUniform1f(pass.at("uHandCut"), pack ? 0.57F : 0.0F);
        GL20.glUniform1f(pass.at("uCloudY"), (float) (mc.level.effects().getCloudHeight() - cam.y));
        GL20.glUniform1f(pass.at("uReach"), reach);
        MobShadows.uniforms(pass.at("uShadowIndex"), pass.at("uShadowVP[0]"));
        GL20.glUniform1i(pass.at("uLightCount"), LIGHTS.lightCount);
        GL20.glUniform4fv(pass.at("uPos[0]"), LIGHTS.pos);
        GL20.glUniform4fv(pass.at("uColor[0]"), LIGHTS.color);
        GL20.glUniform4fv(pass.at("uDir[0]"), LIGHTS.dir);
        GL20.glUniform1i(pass.at("uBodyCount"), LIGHTS.bodyCount);
        if (LIGHTS.bodyCount > 0) {
            GL20.glUniform4fv(pass.at("uSphere[0]"), LIGHTS.sphere);
            GL20.glUniform3fv(pass.at("uRange[0]"), LIGHTS.range);
            GL20.glUniform4fv(pass.at("uBox[0]"), LIGHTS.box);
        }
    }

    private static void resolve(Camera camera, Vec3 cam) {
        use(resolve, outputTex, history[frame], width, height, cam);
        ROCKS.uniform(resolve.at("uRockOrigin"), cam);
        GL20.glUniform1i(resolve.at("uBodyCount"), LIGHTS.bodyCount);
        GL20.glUniform4fv(resolve.at("uBodyA[0]"), LIGHTS.bodyA);
        GL20.glUniform4fv(resolve.at("uBodyB[0]"), LIGHTS.bodyB);
        GL20.glUniformMatrix4fv(resolve.at("uPrevViewProj"), false, previousViewProjection.get(prevMatrix));
        GL20.glUniform3f(resolve.at("uCamDelta"), (float) (cam.x - previousCamera.x),
                (float) (cam.y - previousCamera.y), (float) (cam.z - previousCamera.z));
        Vec3 look = new Vec3(camera.getLookVector());
        double motion = look.distanceTo(previousLook) + cam.distanceTo(previousCamera);
        for (int i = 0; i < LIGHTS.lightCount * 4; i++) {
            if (i % 4 != 3) {
                motion += Math.abs(LIGHTS.pos[i] - previousPos[i]) + Math.abs(LIGHTS.dir[i] - previousDir[i]);
            }
        }
        float still = (float) Math.max(0.0D, Math.min(1.0D, 1.0D - (motion - 0.002D) / 0.02D));
        previousLook = look;
        System.arraycopy(LIGHTS.pos, 0, previousPos, 0, previousPos.length);
        System.arraycopy(LIGHTS.dir, 0, previousDir, 0, previousDir.length);
        GL20.glUniform1f(resolve.at("uHistoryWeight"), previousCount == LIGHTS.lightCount && historyValid ? 0.88F * still : 0.0F);
        GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        previousViewProjection.set(viewProjection);
        previousCamera = cam;
        previousCount = LIGHTS.lightCount;
        historyValid = true;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onPresent(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL || !pending) return;
        pending = false;
        RenderTarget target = Minecraft.getInstance().getMainRenderTarget();
        if (target.width != width || target.height != height) return;
        try (GlScope ignored = STATE.begin(3, true)) {
            bind(0, outputTex);
            bind(1, sceneTex);
            bind(2, depthTex);
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, target.frameBufferId);
            GL11.glViewport(0, 0, width, height);
            GL30.glBindVertexArray(vao);
            GL20.glUseProgram(present.id);
            GL20.glUniform1i(present.at("uOut"), 0);
            GL20.glUniform1i(present.at("uScene"), 1);
            GL20.glUniform1i(present.at("uDepth"), 2);
            // Оба режима без Iris передают RGB добавки и долю замены фона.
            // Когда ванильный свет сохранён, эта доля равна нулю.
            GL20.glUniform1i(present.at("uUseMask"), pendingPack ? 0 : 1);
            GL20.glUniform1f(present.at("uHandCut"), pendingPack ? 0.57F : 0.0F);
            boolean beam = false;
            for (int i = 0; i < LIGHTS.lightCount; i++) beam |= LIGHTS.color[i * 4 + 3] > 0.0F;
            GL20.glUniform1f(present.at("uBeam"), beam ? 1.0F : 0.0F);
            GL20.glUniformMatrix4fv(present.at("uInvViewProj"), false, matrix);
            GL11.glDrawArrays(GL11.GL_TRIANGLES, 0, 3);
        } catch (RuntimeException e) {
            fail(e);
        }
    }

    private static float wrap(double world, int cells) {
        double v = world * 0.5D % cells;
        return (float) (v < 0 ? v + cells : v);
    }

    private static void bind(int unit, int texture) {
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
    }

    private static void bindVolume(int unit, int texture) {
        GL13.glActiveTexture(GL13.GL_TEXTURE0 + unit);
        GL11.glBindTexture(GL12.GL_TEXTURE_3D, texture);
    }

    private static void use(Pass pass, int first, int second, int w, int h, Vec3 cam) {
        GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer);
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, first, 0);
        GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT1, GL11.GL_TEXTURE_2D, second, 0);
        if (second == 0) GL11.glDrawBuffer(GL30.GL_COLOR_ATTACHMENT0);
        else GL20.glDrawBuffers(BOTH);
        GL11.glViewport(0, 0, w, h);
        prepare(pass, cam);
    }

    private static void prepare(Pass pass, Vec3 cam) {
        GL20.glUseProgram(pass.id);
        GL20.glUniformMatrix4fv(pass.at("uInvViewProj"), false, matrix);
        GL20.glUniform3f(pass.at("uCamFract"), (float) (cam.x - Math.floor(cam.x)),
                (float) (cam.y - Math.floor(cam.y)), (float) (cam.z - Math.floor(cam.z)));
        GL20.glUniform3f(pass.at("uGridOrigin"), (float) (GRID.origin.getX() - cam.x),
                (float) (GRID.origin.getY() - cam.y), (float) (GRID.origin.getZ() - cam.z));
        GL20.glUniform3i(pass.at("uGridOffset"), GRID.origin.getX() & (VoxelGrid.SIZE - 1),
                GRID.origin.getY() & (VoxelGrid.HEIGHT - 1), GRID.origin.getZ() & (VoxelGrid.SIZE - 1));
    }

    private static void init() throws IOException {
        light = link("light.fsh", "outLight", "outAir");
        composite = link("composite.fsh", "outAdded");
        if (DARKNESS_MOD) present = link("present.fsh", "fragColor");
        vao = GL30.glGenVertexArrays();
        framebuffer = GL30.glGenFramebuffers();
    }

    private static Pass link(String fragment, String... outputs) throws IOException {
        String shared = fragment.equals("light.fsh") || fragment.equals("composite.fsh") ? read("lighting.glsl") : "";
        String source = read("common.glsl") + "\n" + shared + "\n" + read(fragment);
        int vs = compile(GL20.GL_VERTEX_SHADER, read("light.vsh"), "light.vsh");
        int fs = 0, program = 0;
        try {
            fs = compile(GL20.GL_FRAGMENT_SHADER, source, fragment);
            program = GL20.glCreateProgram();
            GL20.glAttachShader(program, vs);
            GL20.glAttachShader(program, fs);
            for (int i = 0; i < outputs.length; i++) GL30.glBindFragDataLocation(program, i, outputs[i]);
            GL20.glLinkProgram(program);
            if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
                throw new IllegalStateException(fragment + ": " + GL20.glGetProgramInfoLog(program));
            }
            return new Pass(program);
        } catch (RuntimeException e) {
            if (program != 0) GL20.glDeleteProgram(program);
            throw e;
        } finally {
            GL20.glDeleteShader(vs);
            if (fs != 0) GL20.glDeleteShader(fs);
        }
    }

    static String read(String name) throws IOException {
        var id = ResourceLocation.fromNamespaceAndPath(LightOn.MODID, "shaders/engine/" + name);
        try (var in = Minecraft.getInstance().getResourceManager().open(id)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    static int compile(int type, String source, String name) {
        int shader = GL20.glCreateShader(type);
        GL20.glShaderSource(shader, source);
        GL20.glCompileShader(shader);
        if (GL20.glGetShaderi(shader, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
            String log = GL20.glGetShaderInfoLog(shader);
            GL20.glDeleteShader(shader);
            throw new IllegalStateException(name + ": " + log);
        }
        return shader;
    }

    private static void resize(int w, int h, boolean pack) {
        if (w == width && h == height && packBuffers == pack) {
            return;
        }
        if (sceneTex != 0) {
            for (int id : new int[]{sceneTex, depthTex, lightTex, airTex, addedTex, outputTex, history[0], history[1]}) {
                if (id != 0) GL11.glDeleteTextures(id);
            }
        }
        packBuffers = pack;
        width = w;
        height = h;
        historyValid = false;
        int sw = (w + SCALE - 1) / SCALE;
        int sh = (h + SCALE - 1) / SCALE;
        sceneTex = texture2d(w, h, GL11.GL_RGBA16, GL11.GL_RGBA, GL11.GL_UNSIGNED_SHORT, GL11.GL_NEAREST);
        depthTex = texture2d(w, h, GL30.GL_DEPTH_COMPONENT32F, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, GL11.GL_NEAREST);
        lightTex = texture2d(sw, sh, GL30.GL_RGBA16F, GL11.GL_RGBA, GL11.GL_FLOAT, GL11.GL_NEAREST);
        airTex = texture2d(sw, sh, GL30.GL_RGBA16F, GL11.GL_RGBA, GL11.GL_FLOAT, GL11.GL_LINEAR);
        addedTex = outputTex = history[0] = history[1] = 0;
        if (pack || DARKNESS_MOD) {
            outputTex = texture2d(w, h, GL11.GL_RGBA16, GL11.GL_RGBA, GL11.GL_UNSIGNED_SHORT, GL11.GL_NEAREST);
        }
        if (pack) {
            addedTex = texture2d(w, h, GL30.GL_RGBA16F, GL11.GL_RGBA, GL11.GL_FLOAT, GL11.GL_NEAREST);
            history[0] = texture2d(w, h, GL30.GL_RGBA16F, GL11.GL_RGBA, GL11.GL_FLOAT, GL11.GL_LINEAR);
            history[1] = texture2d(w, h, GL30.GL_RGBA16F, GL11.GL_RGBA, GL11.GL_FLOAT, GL11.GL_LINEAR);
        }
    }

    static int texture2d(int w, int h, int internal, int format, int type, int minFilter) {
        int old = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        int id = GL11.glGenTextures();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, id);
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, internal, w, h, 0, format, type, 0L);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, minFilter);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER,
                minFilter == GL11.GL_LINEAR ? GL11.GL_LINEAR : GL11.GL_NEAREST);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, old);
        return id;
    }

    private static void updateBounce() {
        if (LIGHTS.seeds.isEmpty()) {
            if (hadSeeds) BOUNCE.reset();
            hadSeeds = bounceValid = false;
            nextBounce = 0;
            return;
        }
        hadSeeds = true;
        if (BOUNCE.collect()) {
            try (GlScope.Upload ignored = new GlScope.Upload()) {
                if (bounceTex == 0) {
                    bounceTex = volume(GL11.GL_LINEAR);
                    GL12.glTexImage3D(GL12.GL_TEXTURE_3D, 0, GL11.GL_RGB8, BounceLight.SIZE, BounceLight.HEIGHT,
                            BounceLight.SIZE, 0, GL11.GL_RGB, GL11.GL_UNSIGNED_BYTE, 0L);
                }
                GL11.glBindTexture(GL12.GL_TEXTURE_3D, bounceTex);
                GL12.glTexSubImage3D(GL12.GL_TEXTURE_3D, 0, 0, 0, 0, BounceLight.SIZE, BounceLight.HEIGHT,
                        BounceLight.SIZE, GL11.GL_RGB, GL11.GL_UNSIGNED_BYTE, BOUNCE.data);
                bounceValid = true;
            }
        }
        long now = System.nanoTime();
        if ((nextBounce == 0 || now - nextBounce >= 0) && BOUNCE.start(GRID, LIGHTS.seeds)) {
            nextBounce = now + 100_000_000L;
        }
    }

    static int volume(int filter) {
        int id = GL11.glGenTextures();
        GL11.glBindTexture(GL12.GL_TEXTURE_3D, id);
        GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_MIN_FILTER, filter);
        GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_MAG_FILTER, filter);
        GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_WRAP_S, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL11.GL_TEXTURE_WRAP_T, GL12.GL_CLAMP_TO_EDGE);
        GL11.glTexParameteri(GL12.GL_TEXTURE_3D, GL12.GL_TEXTURE_WRAP_R, GL12.GL_CLAMP_TO_EDGE);
        return id;
    }

    private static void uploadShapes() {
        if (shapeTex != 0 && !BlockShapes.dirty) return;
        if (shapeTex == 0) {
            shapeTex = texture2d(BlockShapes.WIDTH, BlockShapes.ROWS, GL30.GL_RGB8UI, GL30.GL_RGB_INTEGER,
                    GL11.GL_UNSIGNED_BYTE, GL11.GL_NEAREST);
        }
        bind(7, shapeTex);
        try (GlScope.Upload ignored = new GlScope.Upload()) {
            GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, BlockShapes.WIDTH, BlockShapes.ROWS,
                    GL30.GL_RGB_INTEGER, GL11.GL_UNSIGNED_BYTE, BlockShapes.table);
            BlockShapes.dirty = false;
        }
    }

    private static void uploadVoxels() {
        try (GlScope.Upload ignored = new GlScope.Upload()) {
            if (voxelTex == 0) {
                voxelTex = volume(GL11.GL_NEAREST);
                GL12.glTexImage3D(GL12.GL_TEXTURE_3D, 0, GL30.GL_RGB8UI, VoxelGrid.SIZE, VoxelGrid.HEIGHT,
                        VoxelGrid.SIZE, 0, GL30.GL_RGB_INTEGER, GL11.GL_UNSIGNED_BYTE, 0L);
            }
            GL11.glBindTexture(GL12.GL_TEXTURE_3D, voxelTex);
            int side = VoxelGrid.SIDE;
            for (VoxelGrid.Tile t : GRID.tiles) {
                if (!t.upload) continue;
                GL12.glTexSubImage3D(GL12.GL_TEXTURE_3D, 0, t.pos.minBlockX() & (VoxelGrid.SIZE - 1),
                        t.pos.minBlockY() & (VoxelGrid.HEIGHT - 1), t.pos.minBlockZ() & (VoxelGrid.SIZE - 1),
                        side, side, side, GL30.GL_RGB_INTEGER, GL11.GL_UNSIGNED_BYTE, t.valid ? t.data : GRID.unknown);
                t.upload = false;
            }
        }
    }
}
