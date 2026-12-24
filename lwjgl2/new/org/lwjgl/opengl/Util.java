package org.lwjgl.opengl;

public final class Util {
    public static String translateGLErrorString(int error) {
        switch (error) {
            case GL11.GL_NO_ERROR: return "No error";
            case GL11.GL_INVALID_ENUM: return "Invalid enum";
            case GL11.GL_INVALID_VALUE: return "Invalid value";
            case GL11.GL_INVALID_OPERATION: return "Invalid operation";
            case GL11.GL_STACK_OVERFLOW: return "Stack overflow";
            case GL11.GL_STACK_UNDERFLOW: return "Stack underflow";
            case GL11.GL_OUT_OF_MEMORY: return "Out of memory";
            case GL30.GL_INVALID_FRAMEBUFFER_OPERATION: return "Invalid framebuffer operation";
            default: return null;
        }
    }
}
