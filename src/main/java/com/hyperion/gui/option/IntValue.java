package com.hyperion.gui.option;

import java.lang.reflect.Field;
import com.hyperion.core.HyperionConfig;

/** Leitura/gravacao do valor real de uma opcao (booleanos como 0/1). */
public abstract class IntValue {

    public abstract int get();

    public abstract void set(int v);

    /** Campo boolean/int publico de HyperionConfig; {@code after} roda depois de gravar (pode ser null). */
    public static IntValue config(String field, final Runnable after) {
        final Field f;
        try {
            f = HyperionConfig.class.getField(field);
        } catch (NoSuchFieldException e) {
            throw new IllegalArgumentException("HyperionConfig." + field, e);
        }
        final boolean bool = f.getType() == boolean.class;
        return new IntValue() {
            public int get() {
                try {
                    return bool ? (f.getBoolean(null) ? 1 : 0) : f.getInt(null);
                } catch (IllegalAccessException e) {
                    throw new IllegalStateException(e);
                }
            }

            public void set(int v) {
                try {
                    if (bool) f.setBoolean(null, v != 0);
                    else f.setInt(null, v);
                } catch (IllegalAccessException e) {
                    throw new IllegalStateException(e);
                }
                if (after != null) after.run();
            }
        };
    }

    public static IntValue config(String field) {
        return config(field, null);
    }
}
