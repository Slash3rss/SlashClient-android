package pl.slashclient.boot;

import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Hashtable;
import javax.naming.NamingException;
import javax.naming.spi.InitialContextFactory;
import javax.naming.spi.NamingManager;

/**
 * What boot/ does, for Java 8 and Forge before 1.17: the phone's DNS servers for SRV records, the older LWJGL, and then the game.
 * shortcut: names with "_" to which some servers' SRV records lead are not looked up here, as Java 8 has another way for that.
 */
public class Main {
    public static void main(String[] args) throws Throwable {
        NamingManager.setInitialContextFactoryBuilder(wanted -> env -> {
            Hashtable<Object, Object> copy = new Hashtable<>(env);
            if ("dns:".equals(copy.get("java.naming.provider.url"))) copy.put("java.naming.provider.url", dnsUrls());
            try {
                return ((InitialContextFactory) Class.forName((String) copy.get("java.naming.factory.initial")).newInstance()).getInitialContext(copy);
            } catch (ReflectiveOperationException e) {
                throw new NamingException(e.toString());
            }
        });
        // asked once, Java remembers it: a mod can turn the desktop windows on, which Android does not have
        java.awt.GraphicsEnvironment.isHeadless();
        String lwjgl = System.getProperty("slash.lwjgl");
        if (lwjgl != null) olderLwjgl(lwjgl);
        ClassLoader loader = Main.class.getClassLoader();
        String game = System.getProperty("slash.game");
        if (game != null) {
            String[] jars = game.split(":");
            URL[] urls = new URL[jars.length];
            for (int i = 0; i < jars.length; i++) urls[i] = new File(jars[i]).toURI().toURL();
            loader = new URLClassLoader(urls, loader);
            Thread.currentThread().setContextClassLoader(loader);
        }
        Class.forName(System.getProperty("slash.main"), true, loader).getMethod("main", String[].class).invoke(null, (Object) args);
    }

    static void olderLwjgl(String tag) throws IOException {
        String libs = System.getProperty("org.lwjgl.librarypath");
        Path dir = Files.createDirectories(Paths.get(System.getProperty("java.io.tmpdir"), "lwjgl" + tag));
        try (DirectoryStream<Path> all = Files.newDirectoryStream(Paths.get(libs), "liblwjgl" + tag + "*.so")) {
            for (Path lib : all) {
                Path link = dir.resolve(lib.getFileName().toString().replace(tag, ""));
                Files.deleteIfExists(link);
                Files.createSymbolicLink(link, lib);
            }
        }
        System.setProperty("org.lwjgl.librarypath", dir + ":" + libs);
    }

    static String dnsUrls() {
        StringBuilder out = new StringBuilder();
        try {
            for (String s : Files.readAllLines(Paths.get(System.getProperty("slash.dns")))) {
                if (!s.trim().isEmpty()) out.append(out.length() == 0 ? "" : " ").append("dns://").append(s.contains(":") ? "[" + s + "]" : s);
            }
        } catch (Exception e) {
            System.err.println("DNS servers: " + e);
        }
        return out.length() == 0 ? "dns://1.1.1.1" : out.toString();
    }
}
