package fr.kneaxy.apparition.core;

import java.util.Map;
import net.minecraftforge.fml.relauncher.IFMLLoadingPlugin;

/** Loads the changes made to the game: see {@link Transformer}. */
@IFMLLoadingPlugin.Name("Instant Spawn Points")
@IFMLLoadingPlugin.MCVersion("1.12.2")
@IFMLLoadingPlugin.TransformerExclusions("fr.kneaxy.apparition.core")
@IFMLLoadingPlugin.SortingIndex(1001) // after Forge has renamed the game's methods
public final class Plugin implements IFMLLoadingPlugin {
    @Override public String[] getASMTransformerClass() { return new String[] {"fr.kneaxy.apparition.core.Transformer"}; }
    @Override public String getModContainerClass() { return null; }
    @Override public String getSetupClass() { return null; }
    @Override public void injectData(Map<String, Object> data) {}
    @Override public String getAccessTransformerClass() { return null; }
}