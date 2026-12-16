package newgrimbreak;

import meteordevelopment.meteorclient.addons.MeteorAddon;
import meteordevelopment.meteorclient.systems.modules.Category;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.render.DisplayItemUtils;
import net.minecraft.world.item.Items;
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
