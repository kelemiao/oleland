package io.github.kelemiao.oleland.compat;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;

/** ModMenu 入口：在模组菜单里给 Oleland 一个设置界面。 */
public final class OlelandModMenu implements ModMenuApi {
    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() {
        return OlelandConfigScreen::new;
    }
}
