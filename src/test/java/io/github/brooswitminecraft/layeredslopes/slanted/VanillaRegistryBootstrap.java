package io.github.brooswitminecraft.layeredslopes.slanted;

/**
 * MINECRAFT-626 round 10: a no-boot way to get real vanilla {@code Block}/{@code BlockState}
 * data (material/collision properties -- stone vs. bamboo vs. air) usable in a plain JUnit test,
 * after round 8 and round 9's first attempt both confirmed that constructing an actual registered
 * MOD {@code Block} cannot be done boot-free: {@code Block.Properties.of()} needs {@code
 * Bootstrap.bootStrap()} to have run first (vanilla's own registries reject writes before that,
 * "Not bootstrapped"), and modded {@code Bootstrap.bootStrap()} itself needs a real FML-loaded
 * mod environment ({@code NullPointerException} from NeoForge's {@code
 * FeatureFlagLoader#loadModdedFlags}, since {@code LoadingModList.get()} is null outside one).
 *
 * <p>This round's fix needs none of that: {@link CornerHeights}'s classification only ever reads
 * EXISTING vanilla {@code BlockState}s ({@code Blocks.STONE}, {@code Blocks.BAMBOO}, ...) as
 * NEIGHBORS -- it never constructs a new {@code Block}. {@code Bootstrap.bootStrap()}'s own body
 * (decompiled and read, not guessed) runs vanilla's real registry population (`FireBlock
 * .bootStrap()`, `BuiltInRegistries.bootStrap()`, ...) BEFORE its one call that needs an actual
 * loaded mod list ({@code CreativeModeTabs.validate()}, which transitively loads the client's
 * {@code en_us.json} lang asset to validate translation keys -- an asset that simply isn't on
 * this test classpath, since nothing here needs it) -- so by the time that one step throws, every
 * vanilla block/item the rest of this module's tests actually touch is already fully populated
 * and usable. Confirmed empirically: a probe that caught that specific exception and kept going
 * showed {@code Blocks.STONE}/{@code Blocks.BAMBOO}/{@code Blocks.AIR} all resolve correctly and
 * {@code BlockState#isCollisionShapeFullBlock} on them returns the real, correct answer.
 *
 * <p>{@code LoadingModList.of(...)} with all-empty lists stands in for "no mods are loaded" --
 * genuinely true here, nothing fake about it -- which is enough to stop {@code
 * FeatureFlagLoader#loadModdedFlags} (reached from inside {@code Bootstrap.bootStrap()} via
 * {@code Blocks}' own static init) from NPEing on a null {@code LoadingModList}; it then just
 * iterates zero mod files and does nothing, which is exactly correct for a vanilla-only check.
 *
 * <p>{@link net.minecraft.server.Bootstrap#bootStrap} latches a private {@code isBootstrapped}
 * flag to {@code true} as its very FIRST action, before any of the actual work -- so once this
 * has run once in a given JVM (Gradle's {@code test} task normally forks one JVM for an entire
 * run, not one per class), every later call is an instant no-op; the ~10s real registry
 * population cost measured here is paid at most once per test run, not per test.
 *
 * <p>Public (MINECRAFT-635): originally package-private to {@code .slanted}, widened so other
 * no-boot tests needing real vanilla {@code Block}/{@code BlockState} data -- e.g. {@code
 * LayeredSnowBlockSupportTest} checking {@code Blocks.STONE}/{@code Blocks.AIR} -- can reuse this
 * exact bootstrap instead of duplicating it.
 */
public final class VanillaRegistryBootstrap {
    private static boolean attempted;

    private VanillaRegistryBootstrap() {}

    public static synchronized void ensure() {
        if (attempted) {
            return;
        }
        attempted = true;
        try {
            net.neoforged.fml.loading.LoadingModList.of(
                    java.util.List.of(), java.util.List.of(), java.util.List.of(),
                    java.util.List.of(), java.util.Map.of());
        } catch (RuntimeException ignoredAlreadySetByAnotherTestClass) {
            // Harmless: some other test class in this same JVM already did this.
        }
        net.minecraft.SharedConstants.tryDetectVersion();
        try {
            net.minecraft.server.Bootstrap.bootStrap();
        } catch (Throwable ignoredMissingClientLangAssetDuringCreativeModeTabsValidate) {
            // See this class's own doc: everything this module's tests actually need (Blocks,
            // Items, BuiltInRegistries) is already populated by the time this specific step
            // throws, so swallowing it here is deliberate, not a bug being hidden.
        }
    }
}
