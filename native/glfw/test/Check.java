// What Minecraft before 26.3 does with LWJGL at the start, with that version's own LWJGL jars and our natives.
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWErrorCallback;
import org.lwjgl.glfw.GLFWVidMode;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL32C;
import org.lwjgl.stb.STBImage;
import org.lwjgl.stb.STBImageWrite;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.tinyfd.TinyFileDialogs;

public class Check {
    static int bad;

    static void expect(String what, boolean ok, Object got) {
        System.out.println((ok ? "ok   " : "BAD  ") + what + ": " + got);
        if (!ok) bad++;
    }

    public static void main(String[] args) throws Exception {
        expect("LWJGL on Java " + Runtime.version().feature(), true, org.lwjgl.Version.getVersion());
        GLFWErrorCallback.create((code, text) -> System.out.println("GLFW: " + code + " " + MemoryUtil.memUTF8(text))).set();
        expect("init", GLFW.glfwInit(), GLFW.glfwGetVersionString());
        GLFWVidMode mode = GLFW.glfwGetVideoMode(GLFW.glfwGetPrimaryMonitor());
        expect("screen", mode.width() > 0 && mode.redBits() == 8, mode.width() + "x" + mode.height() + "@" + mode.refreshRate());
        GLFW.glfwDefaultWindowHints();
        GLFW.glfwWindowHint(GLFW.GLFW_CLIENT_API, GLFW.GLFW_OPENGL_API);
        GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MAJOR, 3);
        GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MINOR, 2);
        GLFW.glfwWindowHint(GLFW.GLFW_OPENGL_PROFILE, GLFW.GLFW_OPENGL_CORE_PROFILE);
        GLFW.glfwWindowHint(GLFW.GLFW_OPENGL_FORWARD_COMPAT, 1);
        long window = GLFW.glfwCreateWindow(854, 480, "Check", 0, 0);
        expect("window", window != 0, window != 0);
        String[] heard = {""};
        GLFW.glfwSetFramebufferSizeCallback(window, (w, x, y) -> heard[0] += "framebuffer " + x + "x" + y + ";");
        GLFW.glfwSetWindowFocusCallback(window, (w, on) -> heard[0] += "focus " + on + ";");
        GLFW.glfwMakeContextCurrent(window);
        GL.createCapabilities();
        expect("OpenGL", GL.getCapabilities().OpenGL32, GL32C.glGetString(GL32C.GL_VERSION) + ", " + GL32C.glGetString(GL32C.GL_RENDERER));
        GLFW.glfwSwapInterval(0);
        GL32C.glClearColor(1, .5f, 0, 1);
        GL32C.glClear(GL32C.GL_COLOR_BUFFER_BIT);
        ByteBuffer pixel = MemoryUtil.memAlloc(4);
        GL32C.glReadPixels(0, 0, 1, 1, GL32C.GL_RGBA, GL32C.GL_UNSIGNED_BYTE, pixel);
        int green = pixel.get(1) & 255;
        expect("clear", (pixel.get(0) & 255) == 255 && Math.abs(green - 128) < 3, (pixel.get(0) & 255) + " " + green);
        // 3.4.3's native has another signature of this one
        long sync = GL32C.glFenceSync(GL32C.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
        GL32C.glDeleteSync(sync);
        for (int i = 0; i < 3; i++) {
            GLFW.glfwSwapBuffers(window);
            GLFW.glfwPollEvents();
        }
        GLFW.glfwSetWindowMonitor(window, GLFW.glfwGetPrimaryMonitor(), 0, 0, 1280, 720, 60);
        GLFW.glfwPollEvents();
        expect("events", heard[0].contains("focus true") && heard[0].contains("framebuffer"), heard[0]);
        expect("OpenGL errors", GL32C.glGetError() == 0, 0);

        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer x = stack.mallocInt(1), y = stack.mallocInt(1), n = stack.mallocInt(1);
            java.nio.file.Path file = java.nio.file.Path.of("check.png");
            STBImageWrite.stbi_write_png(file.toString(), 1, 1, 4, pixel, 4);
            byte[] png = java.nio.file.Files.readAllBytes(file);
            ByteBuffer in = MemoryUtil.memAlloc(png.length).put(png).flip();
            ByteBuffer out = STBImage.stbi_load_from_memory(in, x, y, n, 4);
            expect("png there and back", out != null && (out.get(1) & 255) == green, x.get(0) + "x" + y.get(0));
        }
        expect("tinyfd", TinyFileDialogs.tinyfd_getGlobalChar("tinyfd_version") != null, TinyFileDialogs.tinyfd_getGlobalChar("tinyfd_version"));
        // the rest only has to load; which exist depends on the version
        for (String name : new String[] {"org.lwjgl.openal.ALC", "org.lwjgl.stb.STBVorbis", "org.lwjgl.stb.STBTruetype", "org.lwjgl.stb.STBImageResize", "org.lwjgl.util.freetype.FreeType",
                "org.lwjgl.util.vma.Vma", "org.lwjgl.util.shaderc.Shaderc", "org.lwjgl.util.spvc.Spvc", "org.lwjgl.glfw.GLFWVulkan", "com.sun.jna.Native"}) {
            try {
                Class.forName(name);
                expect(name, true, "loaded");
            } catch (ClassNotFoundException e) {
                System.out.println("--   " + name + ": not in this version");
            } catch (Throwable e) {
                expect(name, false, e + (e.getCause() == null ? "" : " / " + e.getCause()));
            }
        }
        // game threads come and go with a table of Java's functions copied for each: a wrong length of it crashes here
        Thread t = new Thread(() -> { try (MemoryStack s = MemoryStack.stackPush()) { s.mallocInt(4); GLFW.glfwGetTime(); GLFW.glfwPostEmptyEvent(); } });
        t.start();
        t.join();
        GLFW.glfwDestroyWindow(window);
        GLFW.glfwTerminate();
        System.out.println(bad == 0 ? "ALL OK" : bad + " BAD");
        Thread.sleep(200); // the output goes through a pipe
        if (bad > 0) throw new Error(bad + " BAD");
    }
}
