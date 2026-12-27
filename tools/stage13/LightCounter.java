import java.io.*;
import java.lang.instrument.*;
import java.nio.file.*;
import java.security.ProtectionDomain;
import java.util.concurrent.atomic.LongAdder;
import org.objectweb.asm.*;

/**
 * Test agent (never part of the mod): counts light engine work while chunks load, to explain where allocations come from.
 * It adds one call at the start of four vanilla methods and changes nothing else. Totals go to light-counts.csv every
 * 20 ms with the wall clock time, so they can be matched with the phases of gen.json.
 * -javaagent:LightCounter.jar=N makes every LevelChunkSection.recalcBlockCounts call N nanoseconds longer (placebo delay).
 */
public final class LightCounter {
    private static final String[] NAMES = {"batches", "copies", "updates", "recounts"};

    public static void premain(String args, Instrumentation inst) {
        long delay = args == null || args.isEmpty() ? 0 : Long.parseLong(args);
        LongAdder[] totals = new LongAdder[NAMES.length];
        for (int i = 0; i < totals.length; i++) {
            LongAdder total = totals[i] = new LongAdder();
            Runnable count = i < 3 || delay == 0 ? total::increment : () -> {
                total.increment();
                long end = System.nanoTime() + delay;
                while (System.nanoTime() < end) Thread.onSpinWait();
            };
            // Game modules read java.base only, so the call goes through the system properties table.
            System.getProperties().put("lightcounter." + NAMES[i], count);
        }
        inst.addTransformer(new ClassFileTransformer() {
            @Override
            public byte[] transform(ClassLoader loader, String name, Class<?> old, ProtectionDomain domain, byte[] bytes) {
                if (name == null) return null;
                return switch (name) {
                    case "net/minecraft/server/level/ThreadedLevelLightEngine" -> count(bytes, "runUpdate", 0);
                    case "net/minecraft/world/level/lighting/SkyLightSectionStorage$SkyDataLayerStorageMap",
                         "net/minecraft/world/level/lighting/BlockLightSectionStorage$BlockDataLayerStorageMap" -> count(bytes, "copy", 1);
                    case "net/minecraft/server/level/ServerChunkCache" -> count(bytes, "onLightUpdate", 2);
                    case "net/minecraft/world/level/chunk/LevelChunkSection" -> count(bytes, "recalcBlockCounts", 3);
                    default -> null;
                };
            }
        });
        Thread writer = new Thread(() -> write(totals), "light-counter");
        writer.setDaemon(true);
        writer.start();
    }

    private static byte[] count(byte[] bytes, String method, int index) {
        try {
            ClassReader reader = new ClassReader(bytes);
            ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
            int[] found = {0};
            reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
                @Override
                public MethodVisitor visitMethod(int access, String name, String desc, String signature, String[] exceptions) {
                    MethodVisitor out = super.visitMethod(access, name, desc, signature, exceptions);
                    if (!name.equals(method) || (access & (Opcodes.ACC_SYNTHETIC | Opcodes.ACC_ABSTRACT)) != 0) return out;
                    found[0]++;
                    return new MethodVisitor(Opcodes.ASM9, out) {
                        @Override
                        public void visitCode() {
                            super.visitCode();
                            visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/System", "getProperties", "()Ljava/util/Properties;", false);
                            visitLdcInsn("lightcounter." + NAMES[index]);
                            visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/util/Properties", "get", "(Ljava/lang/Object;)Ljava/lang/Object;", false);
                            visitTypeInsn(Opcodes.CHECKCAST, "java/lang/Runnable");
                            visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/lang/Runnable", "run", "()V", true);
                        }
                    };
                }
            }, 0);
            System.err.println("LightCounter: " + reader.getClassName() + "." + method + " x" + found[0]);
            return writer.toByteArray();
        } catch (Throwable t) {
            t.printStackTrace();
            return null;
        }
    }

    private static void write(LongAdder[] totals) {
        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(Path.of("light-counts.csv")))) {
            out.println("epochMs," + String.join(",", NAMES));
            String last = "";
            while (true) {
                StringBuilder line = new StringBuilder();
                for (LongAdder total : totals) line.append(',').append(total.sum());
                if (!line.toString().equals(last)) {
                    out.println(System.currentTimeMillis() + line.toString());
                    out.flush();
                    last = line.toString();
                }
                Thread.sleep(20);
            }
        } catch (IOException | InterruptedException ex) {
            ex.printStackTrace();
        }
    }
}