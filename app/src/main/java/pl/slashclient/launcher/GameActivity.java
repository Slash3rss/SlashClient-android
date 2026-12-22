package pl.slashclient.launcher;

import android.graphics.Point;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ViewGroup;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.libsdl.app.SDLActivity;

/** Trial: starts Minecraft from files already copied to the phone (tools/run.sh). */
public class GameActivity extends SDLActivity {
    private String launchFile;
    private TouchControls controls;

    @Override
    protected void onCreate(Bundle state) {
        try {
            launchFile = writeLaunchFile();
        } catch (IOException | JSONException e) {
            throw new IllegalStateException("The game files are missing, run tools/run.sh", e);
        }
        super.onCreate(state);
        controls = new TouchControls(this);
        addContentView(controls, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        return e.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER && controls.handle(e) || super.dispatchTouchEvent(e);
    }

    /** Back works like Escape instead of throwing the player out of the game. */
    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (e.getKeyCode() != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(e);
        if (e.getAction() == KeyEvent.ACTION_DOWN) onNativeKeyDown(KeyEvent.KEYCODE_ESCAPE);
        else onNativeKeyUp(KeyEvent.KEYCODE_ESCAPE);
        return true;
    }

    @Override
    protected String[] getLibraries() {
        return new String[] {"c++_shared", "SDL3", "slashgame"};
    }

    @Override
    protected String[] getArguments() {
        return new String[] {launchFile};
    }

    /** The game's window counts as resizable, for which SDL would allow portrait: keep the manifest's landscape. */
    @Override
    public void setOrientationBis(int w, int h, boolean resizable, String hint) {}

    /** The lines native/game.cpp reads. */
    private String writeLaunchFile() throws IOException, JSONException {
        File game = new File(getFilesDir(), "game");
        String libs = getApplicationInfo().nativeLibraryDir;
        JSONObject launch = new JSONObject(new String(Files.readAllBytes(new File(game, "launch.json").toPath())));

        List<String> out = new ArrayList<>();
        out.add(new File(getFilesDir(), "jre").getPath());
        out.add(game.getPath());
        out.add(launch.getString("mainClass").replace('.', '/'));

        StringBuilder cp = new StringBuilder();
        JSONArray jars = launch.getJSONArray("classpath");
        for (int i = 0; i < jars.length(); i++) cp.append(i == 0 ? "" : ":").append(game).append('/').append(jars.getString(i));
        out.add("-Djava.class.path=" + cp);
        out.add("-Xmx2G");
        out.add("-XX:StackShadowPages=32");
        out.add("--enable-native-access=ALL-UNNAMED");
        out.add("--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED");
        out.add("-Djava.io.tmpdir=" + getCacheDir());
        out.add("-Djava.awt.headless=true");
        out.add("-Djava.library.path=" + libs);
        out.add("-Dorg.lwjgl.librarypath=" + libs);
        out.add("-Dorg.lwjgl.vulkan.libname=libslashvulkan.so");
        // the game checks that some OpenGL can be loaded, even when it draws with Vulkan
        out.add("-Dorg.lwjgl.egl.libname=libEGL.so");
        // the phone's own allocator, instead of one more library to build
        out.add("-Dorg.lwjgl.system.allocator=system");
        out.add("-Djna.boot.library.path=" + libs);
        out.add("-Djna.nosys=true");
        out.add("-DFabricMcEmu=net.minecraft.client.main.Main");
        out.add("-Dminecraft.launcher.brand=SlashClient");
        out.add("--");
        // without the real size the game assumes 854x480 and puts every touch in the wrong place
        Point screen = new Point();
        getWindowManager().getDefaultDisplay().getRealSize(screen);
        String[] args = {
            "--width", "" + Math.max(screen.x, screen.y), "--height", "" + Math.min(screen.x, screen.y),
            "--username", "Proba", "--uuid", "00000000000040008000000000000001", "--accessToken", "0",
            "--version", launch.getString("version"), "--gameDir", game.getPath(), "--assetsDir", game + "/assets",
            "--assetIndex", launch.getString("assetIndex"), "--versionType", "release"};
        for (String a : args) out.add(a);

        File file = new File(getCacheDir(), "launch.txt");
        Files.write(file.toPath(), out);
        return file.getPath();
    }
}
