    public static void glShaderSource(int shader, ByteBuffer text) {
        glShaderSource(shader, org.lwjgl.system.MemoryUtil.memUTF8(text));
    }
    public static void glUniform1(int location, FloatBuffer values) { glUniform1fv(location, values); }
    public static void glUniform1(int location, IntBuffer values) { glUniform1iv(location, values); }
    public static void glUniform2(int location, FloatBuffer values) { glUniform2fv(location, values); }
    public static void glUniform2(int location, IntBuffer values) { glUniform2iv(location, values); }
    public static void glUniform3(int location, FloatBuffer values) { glUniform3fv(location, values); }
    public static void glUniform3(int location, IntBuffer values) { glUniform3iv(location, values); }
    public static void glUniform4(int location, FloatBuffer values) { glUniform4fv(location, values); }
    public static void glUniform4(int location, IntBuffer values) { glUniform4iv(location, values); }
    public static void glUniformMatrix2(int location, boolean transpose, FloatBuffer values) { glUniformMatrix2fv(location, transpose, values); }
    public static void glUniformMatrix3(int location, boolean transpose, FloatBuffer values) { glUniformMatrix3fv(location, transpose, values); }
    public static void glUniformMatrix4(int location, boolean transpose, FloatBuffer values) { glUniformMatrix4fv(location, transpose, values); }
    public static int glGetProgram(int program, int name) { return glGetProgrami(program, name); }
    public static int glGetShader(int shader, int name) { return glGetShaderi(shader, name); }
    public static void glGetProgram(int program, int name, IntBuffer values) { glGetProgramiv(program, name, values); }
    public static void glGetShader(int shader, int name, IntBuffer values) { glGetShaderiv(shader, name, values); }
    public static void glGetUniform(int program, int location, FloatBuffer values) { glGetUniformfv(program, location, values); }
    public static void glGetUniform(int program, int location, IntBuffer values) { glGetUniformiv(program, location, values); }
    public static void glVertexAttribPointer(int index, int size, boolean normalized, int stride, FloatBuffer pointer) { glVertexAttribPointer(index, size, GL11.GL_FLOAT, normalized, stride, pointer); }
