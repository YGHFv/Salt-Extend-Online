package io.github.yghfv.saltneri.plugin.host;

import androidx.compose.runtime.MutableState;

/** Temporary override of the state observed by Salt's settings page and energy manager. */
public final class SaltPowerSaving implements AutoCloseable {
    private final MutableState<Boolean> state;
    private boolean restore;

    private SaltPowerSaving(MutableState<Boolean> state) {
        this.state = state;
    }

    public static SaltPowerSaving suspend(ClassLoader loader) {
        SaltPowerSaving override = null;
        try {
            override = new SaltPowerSaving(findState(loader));
            override.restore = override.state.getValue();
            // AppConfig.setPowerSaving also writes to Spkv. Keep this change session-local
            // so a crash or a forced exit cannot overwrite the user's preference.
            if (override.restore) override.state.setValue(false);
            return override;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            if (override != null) override.close();
            System.getLogger(SaltPowerSaving.class.getName()).log(System.Logger.Level.WARNING,
                    "Cannot suspend Salt power saving", failure);
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    static MutableState<Boolean> findState(ClassLoader loader) throws ReflectiveOperationException {
        Class<?> config = Class.forName("com.xuncorp.voxzen.util.AppConfig", false, loader);
        var property = config.getDeclaredField("powerSaving$delegate");
        property.setAccessible(true);
        Object delegate = property.get(null);
        var field = delegate.getClass().getDeclaredField("state");
        field.setAccessible(true);
        if (!(field.get(delegate) instanceof MutableState<?> state) || !(state.getValue() instanceof Boolean))
            throw new NoSuchFieldException("Unsupported Salt power saving state");
        return (MutableState<Boolean>) state;
    }

    @Override public void close() {
        if (!restore) return;
        try {
            state.setValue(true);
            restore = false;
        } catch (RuntimeException | LinkageError failure) {
            System.getLogger(SaltPowerSaving.class.getName()).log(System.Logger.Level.WARNING,
                    "Cannot restore Salt power saving", failure);
        }
    }
}
