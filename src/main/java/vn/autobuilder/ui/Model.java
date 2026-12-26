package vn.autobuilder.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleFunction;
import java.util.function.DoubleSupplier;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/** Dữ liệu hiển thị trên ClickGui: danh mục → module → cài đặt. */
public final class Model {
    private Model() {}

    public record Category(String name, String icon, String description, List<Module> modules) {}

    public static final class Module {
        public final String id, name, description;
        /** null = module không có công tắc bật/tắt (chỉ có cài đặt). */
        public final BooleanSupplier enabled;
        public final Runnable toggle;
        public final List<Setting> settings = new ArrayList<>();

        public Module(String id, String name, String description, BooleanSupplier enabled, Runnable toggle) {
            this.id = id; this.name = name; this.description = description; this.enabled = enabled; this.toggle = toggle;
        }
        public Module add(Setting s) { settings.add(s); return this; }
        public boolean on() { return enabled != null && enabled.getAsBoolean(); }
    }

    public sealed interface Setting permits Toggle, Slider, Choice, Action, Info, ColorValue {}

    public record Toggle(String name, String hint, BooleanSupplier get, Consumer<Boolean> set) implements Setting {}
    public record Slider(String name, String hint, double min, double max, DoubleSupplier get, DoubleConsumer set,
                         DoubleFunction<String> format) implements Setting {}
    public record Choice(String name, List<String> values, IntSupplier get, IntConsumer set) implements Setting {}
    public record Action(Supplier<String> label, int color, Runnable run) implements Setting {}
    public record Info(Supplier<List<Line>> lines) implements Setting {}
    public record ColorValue(String name, IntSupplier get, IntConsumer set) implements Setting {}

    public record Line(String text, int color) {}
}
