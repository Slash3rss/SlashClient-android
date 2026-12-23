    public static void glShaderSourceARB(int shader, ByteBuffer text) {
        glShaderSourceARB(shader, org.lwjgl.system.MemoryUtil.memUTF8(text));
    }
    public static void glUniform1ARB(int location, FloatBuffer values) { glUniform1fvARB(location, values); }
    public static void glUniform1ARB(int location, IntBuffer values) { glUniform1ivARB(location, values); }
    public static void glUniform2ARB(int location, FloatBuffer values) { glUniform2fvARB(location, values); }
    public static void glUniform2ARB(int location, IntBuffer values) { glUniform2ivARB(location, values); }
    public static void glUniform3ARB(int location, FloatBuffer values) { glUniform3fvARB(location, values); }
    public static void glUniform3ARB(int location, IntBuffer values) { glUniform3ivARB(location, values); }
    public static void glUniform4ARB(int location, FloatBuffer values) { glUniform4fvARB(location, values); }
    public static void glUniform4ARB(int location, IntBuffer values) { glUniform4ivARB(location, values); }
    public static void glUniformMatrix2ARB(int location, boolean transpose, FloatBuffer values) { glUniformMatrix2fvARB(location, transpose, values); }
    public static void glUniformMatrix3ARB(int location, boolean transpose, FloatBuffer values) { glUniformMatrix3fvARB(location, transpose, values); }
    public static void glUniformMatrix4ARB(int location, boolean transpose, FloatBuffer values) { glUniformMatrix4fvARB(location, transpose, values); }
