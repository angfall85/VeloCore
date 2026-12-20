package dev.velocore.client.config;

/**
 * Vanilla text colours as RGB values. ChatFormatting is deliberately not referenced: javac 21.0.13 rejects the
 * recompiled ChatFormatting class of the development game jar ("bad RuntimeInvisibleParameterAnnotations").
 */
final class Colors {
    static final int WHITE = 0xFFFFFF;
    static final int GRAY = 0xAAAAAA;
    static final int DARK_GRAY = 0x555555;
    static final int GREEN = 0x55FF55;
    static final int YELLOW = 0xFFFF55;
    static final int GOLD = 0xFFAA00;
    static final int RED = 0xFF5555;

    private Colors() {}
}
