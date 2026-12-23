    public static void alListener(int name, FloatBuffer values) { alListenerfv(name, values); }
    public static void alSource(int source, int name, FloatBuffer values) { alSourcefv(source, name, values); }
    public static void alSourceStop(IntBuffer sources) { alSourceStopv(sources); }
