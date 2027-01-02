package khangdz.kxhclient.setting;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import net.minecraft.client.util.InputUtil;

public final class KeySetting extends Setting {
    public static final int NONE = -1;
    private int code = NONE;
    private String label;

    public KeySetting() { super("key", "Keybind"); }

    public int get() { return code; }
    public void set(int value) { code = value > 0 ? value : NONE; label = null; }

    public String label() {
        if (label == null) {
            label = code == NONE ? "None" : InputUtil.Type.KEYSYM.createFromCode(code).getLocalizedText().getString();
        }
        return label;
    }

    @Override public JsonElement toJson() { return new JsonPrimitive(code); }
    @Override public void fromJson(JsonElement json) { set(json.getAsInt()); }
}
