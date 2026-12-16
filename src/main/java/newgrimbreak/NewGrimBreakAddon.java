package newgrimbreak;

import meteordevelopment.meteorclient.addons.MeteorAddon;
import meteordevelopment.meteorclient.systems.modules.Category;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.render.DisplayItemUtils;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.world.item.Items;
import newgrimbreak.compat.LitematicaCompat;
import newgrimbreak.modules.KekMine;
import newgrimbreak.modules.KekNuker;
import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

public class NewGrimBreakAddon extends MeteorAddon {
    public static final Logger LOG = LogUtils.getLogger();
    public static final Category CATEGORY = new Category("New Grim", () -> DisplayItemUtils.toStack(Items.NETHERITE_PICKAXE));

    @Override
    public void onInitialize() {
        LOG.info("Initializing New Grim Break");

        if (FabricLoader.getInstance().isModLoaded("litematica")) {
            try {
                LitematicaCompat.setInstance(
                    (LitematicaCompat) Class.forName("newgrimbreak.compat.LitematicaCompatImpl")
                        .getDeclaredConstructor()
                        .newInstance()
                );
                LOG.info("LitematicaCompat initialized");
            } catch (Throwable t) {
                LOG.error("Failed to initialize LitematicaCompat - is Malilib installed?", t);
            }
        }

        Modules.get().add(new KekMine());
        Modules.get().add(new KekNuker());
    }

    @Override
    public void onRegisterCategories() {
        Modules.registerCategory(CATEGORY);
    }

    @Override
    public String getPackage() {
        return "newgrimbreak";
    }
}
