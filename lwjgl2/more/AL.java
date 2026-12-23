    private static long device, context;

    /** LWJGL 2 opened the sound card itself. */
    public static void create() throws org.lwjgl.LWJGLException {
        if (context != 0) return;
        device = ALC10.alcOpenDevice((java.nio.ByteBuffer) null);
        if (device == 0) throw new org.lwjgl.LWJGLException("no sound device");
        ALCCapabilities can = ALC.createCapabilities(device);
        context = ALC10.alcCreateContext(device, (java.nio.IntBuffer) null);
        if (context == 0 || !ALC10.alcMakeContextCurrent(context)) throw new org.lwjgl.LWJGLException("no sound context");
        createCapabilities(can);
    }

    public static boolean isCreated() { return context != 0; }

    public static void destroy() {
        setCurrentProcess(null);
        if (context == 0) return;
        ALC10.alcMakeContextCurrent(0);
        ALC10.alcDestroyContext(context);
        ALC10.alcCloseDevice(device);
        device = context = 0;
    }
