package pl.slashclient.boot;

import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.net.spi.InetAddressResolver;
import java.net.spi.InetAddressResolverProvider;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Hashtable;
import java.util.List;
import java.util.ServiceLoader;
import java.util.stream.Stream;
import javax.naming.NamingException;
import javax.naming.directory.DirContext;
import javax.naming.directory.InitialDirContext;
import javax.naming.spi.InitialContextFactory;
import javax.naming.spi.NamingManager;

/**
 * Runs before the game, in the game's Java, and makes server addresses work on Android. The game looks up SRV records
 * at the DNS servers from /etc/resolv.conf, which Android does not have, and Android refuses names with "_" in front,
 * to which some servers' SRV records lead. The app writes the phone's DNS servers to the file in -Dslash.dns.
 */
public class Main {
    public static void main(String[] args) throws Throwable {
        NamingManager.setInitialContextFactoryBuilder(wanted -> env -> {
            Hashtable<Object, Object> copy = new Hashtable<>(env);
            if ("dns:".equals(copy.get("java.naming.provider.url"))) copy.put("java.naming.provider.url", dnsUrls());
            String name = (String) copy.get("java.naming.factory.initial");
            for (InitialContextFactory f : ServiceLoader.load(InitialContextFactory.class, ClassLoader.getSystemClassLoader())) {
                if (f.getClass().getName().equals(name)) return f.getInitialContext(copy);
            }
            throw new NamingException("no " + name);
        });
        // asked once, Java remembers it: a mod (MidnightLib) turns the desktop windows on, which Android does not have, and then no picture loads
        java.awt.GraphicsEnvironment.isHeadless();
        // the same with the lookup below: on 1.20 Fabric's own class loader would be the first to look for it, and would not find it
        try {
            InetAddress.getByName("localhost");
        } catch (UnknownHostException e) {
            System.err.println("localhost: " + e);
        }
        String lwjgl = System.getProperty("slash.lwjgl");
        if (lwjgl != null) olderLwjgl(lwjgl);
        // the game shows its own error screens; what gets past them must reach the log
        Class.forName(System.getProperty("slash.main")).getMethod("main", String[].class).invoke(null, (Object) args);
    }

    /**
     * Versions before 26.3 bring an older LWJGL, whose Java side needs its own natives: liblwjgl333*.so for "333". LWJGL looks
     * for the usual names, so they get these in a folder of links, which it searches before the app's own.
     */
    static void olderLwjgl(String tag) throws IOException {
        String libs = System.getProperty("org.lwjgl.librarypath");
        Path dir = Files.createDirectories(Path.of(System.getProperty("java.io.tmpdir"), "lwjgl" + tag));
        try (var all = Files.newDirectoryStream(Path.of(libs), "liblwjgl" + tag + "*.so")) {
            for (Path lib : all) {
                Path link = dir.resolve(lib.getFileName().toString().replace(tag, ""));
                // Android moves the app's folder with every update
                Files.deleteIfExists(link);
                Files.createSymbolicLink(link, lib);
            }
        }
        System.setProperty("org.lwjgl.librarypath", dir + ":" + libs);
    }

    static String dnsUrls() {
        List<String> out = new ArrayList<>();
        try {
            for (String s : Files.readAllLines(Path.of(System.getProperty("slash.dns")))) {
                if (!s.isBlank()) out.add("dns://" + (s.contains(":") ? "[" + s + "]" : s));
            }
        } catch (Exception e) {
            System.err.println("DNS servers: " + e);
        }
        return out.isEmpty() ? "dns://1.1.1.1" : String.join(" ", out);
    }

    /** The phone's own lookup first; names it refuses are asked at the DNS servers directly. */
    public static class Resolver extends InetAddressResolverProvider {
        @Override
        public InetAddressResolver get(Configuration configuration) {
            InetAddressResolver phone = configuration.builtinResolver();
            return new InetAddressResolver() {
                @Override
                public Stream<InetAddress> lookupByName(String host, LookupPolicy policy) throws UnknownHostException {
                    try {
                        return phone.lookupByName(host, policy);
                    } catch (UnknownHostException e) {
                        if (!host.contains("_")) throw e;
                        List<InetAddress> found = ask(host);
                        if (found.isEmpty()) throw e;
                        return found.stream();
                    }
                }

                @Override
                public String lookupByAddress(byte[] address) throws UnknownHostException {
                    return phone.lookupByAddress(address);
                }
            };
        }

        @Override
        public String name() {
            return "slashclient";
        }

        private static List<InetAddress> ask(String host) {
            List<InetAddress> out = new ArrayList<>();
            try {
                Hashtable<String, String> env = new Hashtable<>();
                env.put("java.naming.factory.initial", "com.sun.jndi.dns.DnsContextFactory");
                env.put("java.naming.provider.url", "dns:");
                env.put("com.sun.jndi.dns.timeout.retries", "1");
                DirContext dns = new InitialDirContext(env);
                var found = dns.getAttributes(host, new String[] {"A"}).get("a");
                for (int i = 0; found != null && i < found.size(); i++) {
                    // an address in digits, so this does not come back here
                    out.add(InetAddress.getByAddress(host, InetAddress.ofLiteral(found.get(i).toString()).getAddress()));
                }
                dns.close();
            } catch (NamingException | UnknownHostException | IllegalArgumentException e) {
                System.err.println("DNS lookup of " + host + ": " + e);
            }
            return out;
        }
    }

    // self-check on a PC: java -cp boot.jar -Dslash.main=pl.slashclient.boot.Main$Check -Dslash.dns=<file> pl.slashclient.boot.Main <name>
    public static class Check {
        public static void main(String[] args) throws Exception {
            var env = new Hashtable<String, String>();
            env.put("java.naming.factory.initial", "com.sun.jndi.dns.DnsContextFactory");
            env.put("java.naming.provider.url", "dns:");
            var srv = new InitialDirContext(env).getAttributes("_minecraft._tcp." + args[0], new String[] {"SRV"}).get("srv");
            for (int i = 0; i < srv.size(); i++) {
                String target = srv.get(i).toString().split(" ")[3];
                System.out.println(srv.get(i) + " -> " + Resolver.ask(target.replaceAll("\\.$", "")));
            }
        }
    }
}
