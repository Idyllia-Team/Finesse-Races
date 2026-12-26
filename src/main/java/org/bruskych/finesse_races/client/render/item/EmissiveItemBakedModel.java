package org.bruskych.finesse_races.client.render.item;

import com.mojang.math.Transformation;
import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.BlockElement;
import net.minecraft.client.renderer.block.model.ItemOverrides;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.BlockModelRotation;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.ForgeRenderTypes;
import net.minecraftforge.client.event.ModelEvent;
import net.minecraftforge.client.model.BakedModelWrapper;
import net.minecraftforge.client.model.ForgeFaceData;
import net.minecraftforge.client.model.IQuadTransformer;
import net.minecraftforge.client.model.QuadTransformers;
import net.minecraftforge.client.model.data.ModelData;
import net.minecraftforge.client.model.geometry.UnbakedGeometryHelper;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import org.bruskych.finesse_races.core.FinesseRaces;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Automatically detects and renders optional {@code _e.png} emissive texture overlays
 * for all {@code finesse_races} items without requiring custom JSON model loaders.
 *
 * <p>Example: placing {@code assets/finesse_races/textures/item/race_orb_e.png} next to
 * {@code race_orb.png} makes the painted pixels glow at full brightness in the dark,
 * in hand (1st/3rd person), dropped on the ground, in item frames, and in GUIs.
 */
@Mod.EventBusSubscriber(modid = FinesseRaces.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class EmissiveItemBakedModel extends BakedModelWrapper<BakedModel> {

    private static final String EMISSIVE_SUFFIX = "_e";

    // Fullbright face data with no directional shading
    private static final ForgeFaceData FULLBRIGHT_FACE_DATA =
            new ForgeFaceData(0xFFFFFFFF, 15, 15, false, false);

    // 0.2% uniform micro-scale around item center (0.5, 0.5, 0.5) to prevent Z-fighting on all 6 extruded faces
    private static final IQuadTransformer EMISSIVE_TRANSFORMER = QuadTransformers.applying(
            new Transformation(
                    new Matrix4f()
                            .translate(0.5F, 0.5F, 0.5F)
                            .scale(1.002F, 1.002F, 1.002F)
                            .translate(-0.5F, -0.5F, -0.5F)
            )
    ).andThen(QuadTransformers.settingMaxEmissivity());

    private static final List<RenderType> EMISSIVE_RENDER_TYPES =
            List.of(ForgeRenderTypes.ITEM_UNSORTED_UNLIT_TRANSLUCENT.get());

    private boolean initialized = false;
    @Nullable
    private BakedModel emissiveLayerModel = null;
    @Nullable
    private List<BakedModel> cachedTwoPasses = null;

    // Wraps ItemOverrides so multi-state items (e.g., umbrella_open / umbrella_closed) also get _e.png overlays
    private final ItemOverrides wrappedOverrides;

    private final Map<BakedModel, BakedModel> perspectiveCache = new IdentityHashMap<>();

    private EmissiveItemBakedModel(BakedModel originalModel) {
        super(originalModel);
        this.wrappedOverrides = new EmissiveItemOverrides(originalModel.getOverrides());
    }

    /**
     * Wraps every {@code finesse_races} item inventory model during model baking (startup and F3 + T).
     */
    @SubscribeEvent
    public static void onModifyBakingResult(ModelEvent.ModifyBakingResult event) {
        Map<ResourceLocation, BakedModel> models = event.getModels();
        for (Map.Entry<ResourceLocation, BakedModel> entry : models.entrySet()) {
            ResourceLocation key = entry.getKey();
            if (key instanceof ModelResourceLocation mrl
                    && FinesseRaces.MOD_ID.equals(mrl.getNamespace())
                    && "inventory".equals(mrl.getVariant())) {
                BakedModel original = entry.getValue();
                if (original != null && !(original instanceof EmissiveItemBakedModel)) {
                    entry.setValue(new EmissiveItemBakedModel(original));
                }
            }
        }
    }

    /**
     * Lazily checks the freshly stitched block/item atlas once and bakes any matching {@code _e.png} sprites.
     */
    private void ensureInitialized() {
        if (this.initialized) {
            return;
        }
        this.initialized = true;

        TextureAtlas blockAtlas = Minecraft.getInstance().getModelManager().getAtlas(InventoryMenu.BLOCK_ATLAS);
        Set<ResourceLocation> baseSpriteIds = collectBaseItemSprites(this.originalModel);
        if (baseSpriteIds.isEmpty()) {
            return;
        }

        List<BakedQuad> combinedEmissiveQuads = new ArrayList<>();
        ResourceLocation missingId = MissingTextureAtlasSprite.getLocation();

        for (ResourceLocation spriteId : baseSpriteIds) {
            if (!FinesseRaces.MOD_ID.equals(spriteId.getNamespace())) {
                continue;
            }
            String path = spriteId.getPath();
            if (!path.startsWith("item/") || path.endsWith(EMISSIVE_SUFFIX)) {
                continue;
            }

            ResourceLocation emissiveId = ResourceLocation.fromNamespaceAndPath(
                    spriteId.getNamespace(),
                    path + EMISSIVE_SUFFIX
            );
            TextureAtlasSprite emissiveSprite = blockAtlas.getSprite(emissiveId);
            if (missingId.equals(emissiveSprite.contents().name())) {
                continue;
            }

            List<BlockElement> elements = UnbakedGeometryHelper.createUnbakedItemElements(
                    0, emissiveSprite.contents(), FULLBRIGHT_FACE_DATA
            );
            List<BakedQuad> baked = UnbakedGeometryHelper.bakeElements(
                    elements,
                    material -> emissiveSprite,
                    BlockModelRotation.X0_Y0,
                    emissiveId
            );
            combinedEmissiveQuads.addAll(EMISSIVE_TRANSFORMER.process(baked));
        }

        if (!combinedEmissiveQuads.isEmpty()) {
            this.emissiveLayerModel = new EmissiveLayerModel(
                    this.originalModel,
                    List.copyOf(combinedEmissiveQuads)
            );
            this.cachedTwoPasses = List.of(this.originalModel, this.emissiveLayerModel);
        }
    }

    /**
     * Collects all unique sprite locations referenced by the base item model.
     */
    private static Set<ResourceLocation> collectBaseItemSprites(BakedModel model) {
        Set<ResourceLocation> ids = new LinkedHashSet<>();
        RandomSource random = RandomSource.create(42L);

        for (BakedQuad quad : model.getQuads(null, null, random, ModelData.EMPTY, null)) {
            ids.add(quad.getSprite().contents().name());
        }
        if (ids.isEmpty()) {
            TextureAtlasSprite particle = model.getParticleIcon(ModelData.EMPTY);
            if (particle != null) {
                ids.add(particle.contents().name());
            }
        }
        return ids;
    }

    @Override
    public @NotNull List<BakedModel> getRenderPasses(@NotNull ItemStack itemStack, boolean fabulous) {
        ensureInitialized();
        if (this.emissiveLayerModel == null) {
            return this.originalModel.getRenderPasses(itemStack, fabulous);
        }

        List<BakedModel> basePasses = this.originalModel.getRenderPasses(itemStack, fabulous);
        if (basePasses.size() == 1 && basePasses.get(0) == this.originalModel && this.cachedTwoPasses != null) {
            return this.cachedTwoPasses;
        }

        List<BakedModel> combined = new ArrayList<>(basePasses.size() + 1);
        combined.addAll(basePasses);
        combined.add(this.emissiveLayerModel);
        return combined;
    }

    @Override
    public @NotNull BakedModel applyTransform(
            @NotNull ItemDisplayContext cameraTransformType,
            @NotNull PoseStack poseStack,
            boolean applyLeftHandTransform
    ) {
        BakedModel transformed = this.originalModel.applyTransform(cameraTransformType, poseStack, applyLeftHandTransform);
        if (transformed == this.originalModel) {
            return this;
        }
        return this.perspectiveCache.computeIfAbsent(transformed, EmissiveItemBakedModel::new);
    }

    @Override
    public @NotNull ItemOverrides getOverrides() {
        return this.wrappedOverrides;
    }

    /**
     * Second render pass that emits only the fullbright, unlit {@code _e.png} quads.
     */
    private static final class EmissiveLayerModel extends BakedModelWrapper<BakedModel> {

        private final List<BakedQuad> emissiveQuads;

        private EmissiveLayerModel(BakedModel originalModel, List<BakedQuad> emissiveQuads) {
            super(originalModel);
            this.emissiveQuads = emissiveQuads;
        }

        @Override
        public @NotNull List<BakedQuad> getQuads(
                @Nullable BlockState state,
                @Nullable Direction side,
                @NotNull RandomSource rand,
                @NotNull ModelData data,
                @Nullable RenderType renderType
        ) {
            return side == null ? this.emissiveQuads : Collections.emptyList();
        }

        @Override
        public @NotNull List<BakedQuad> getQuads(
                @Nullable BlockState state,
                @Nullable Direction side,
                @NotNull RandomSource rand
        ) {
            return side == null ? this.emissiveQuads : Collections.emptyList();
        }

        @Override
        public @NotNull List<RenderType> getRenderTypes(@NotNull ItemStack itemStack, boolean fabulous) {
            return EMISSIVE_RENDER_TYPES;
        }
    }

    /**
     * Wraps {@link ItemOverrides} so dynamically resolved override models also support {@code _e.png}.
     */
    private static final class EmissiveItemOverrides extends ItemOverrides {

        private final ItemOverrides delegate;
        private final Map<BakedModel, BakedModel> wrappedCache = new IdentityHashMap<>();

        private EmissiveItemOverrides(ItemOverrides delegate) {
            this.delegate = delegate;
        }

        @Override
        public @Nullable BakedModel resolve(
                @NotNull BakedModel model,
                @NotNull ItemStack stack,
                @Nullable ClientLevel level,
                @Nullable LivingEntity entity,
                int seed
        ) {
            BakedModel base = (model instanceof EmissiveItemBakedModel wrapper) ? wrapper.originalModel : model;
            BakedModel resolved = this.delegate.resolve(base, stack, level, entity, seed);
            if (resolved == null) {
                return null;
            }
            if (resolved == base) {
                return model;
            }
            return this.wrappedCache.computeIfAbsent(resolved, EmissiveItemBakedModel::new);
        }
    }
}