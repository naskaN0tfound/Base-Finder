package com.naska.basefinder;

import com.naska.basefinder.modules.BaseFinder;
import meteordevelopment.meteorclient.addons.MeteorAddon;
import meteordevelopment.meteorclient.systems.modules.Category;
import meteordevelopment.meteorclient.systems.modules.Modules;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class BaseFinderAddon extends MeteorAddon {
    public static final Logger LOG = LoggerFactory.getLogger("BaseFinder");
    public static final Category CATEGORY = new Category("Base Finder");

    @Override
    public void onInitialize() {
        LOG.info("Initializing Base Finder addon");
        Modules.get().add(new BaseFinder());
    }

    @Override
    public void onRegisterCategories() {
        Modules.get().registerCategory(CATEGORY);
    }

    @Override
    public String getPackage() {
        return "com.naska.basefinder";
    }
}
