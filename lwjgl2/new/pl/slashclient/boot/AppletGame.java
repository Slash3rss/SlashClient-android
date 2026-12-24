package pl.slashclient.boot;

import java.applet.Applet;
import java.applet.AppletContext;
import java.applet.AppletStub;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.util.HashMap;
import java.util.Map;

/** Starts games from 1.0 to 1.5.2, which were made for a web page and have no other start that works without a desktop. */
public class AppletGame {
    @SuppressWarnings({"removal", "deprecation"})
    public static void main(String[] args) throws Exception {
        Map<String, String> asked = new HashMap<>();
        for (int i = 0; i + 1 < args.length; i++) if (args[i].startsWith("--")) asked.put(args[i], args[i + 1]);
        Map<String, String> parameters = new HashMap<>();
        parameters.put("username", asked.get("--username"));
        parameters.put("sessionid", asked.get("--session"));
        parameters.put("fullscreen", "false");
        if (asked.containsKey("--server")) {
            parameters.put("server", asked.get("--server"));
            parameters.put("port", asked.getOrDefault("--port", "25565"));
        }
        Class<?> game = Class.forName("net.minecraft.client.Minecraft");
        // the only one it keeps for all: where its files are, else in the player's home folder
        for (Field f : game.getDeclaredFields()) {
            if (f.getType() != File.class || !Modifier.isStatic(f.getModifiers())) continue;
            f.setAccessible(true);
            f.set(null, new File(asked.get("--gameDir")));
        }
        URL site = new URL("http://www.minecraft.net/game/");
        Applet applet = (Applet) Class.forName("net.minecraft.client.MinecraftApplet").getConstructor().newInstance();
        applet.setStub(new AppletStub() {
            @Override
            public boolean isActive() {
                return true;
            }

            @Override
            public URL getDocumentBase() {
                return site;
            }

            @Override
            public URL getCodeBase() {
                return site;
            }

            @Override
            public String getParameter(String name) {
                return parameters.get(name);
            }

            @Override
            public AppletContext getAppletContext() {
                return null;
            }

            @Override
            public void appletResize(int width, int height) {}
        });
        applet.setSize(Integer.parseInt(asked.get("--width")), Integer.parseInt(asked.get("--height")));
        applet.init();
        for (Field f : applet.getClass().getDeclaredFields()) {
            if (f.getType() != game) continue;
            f.setAccessible(true);
            // here and not in a thread of its own, as the window has to belong to this one
            ((Runnable) f.get(applet)).run();
        }
        System.exit(0);
    }
}
