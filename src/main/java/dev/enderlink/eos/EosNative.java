package dev.enderlink.eos;

import com.sun.jna.Callback;
import com.sun.jna.Function;
import com.sun.jna.Library;
import com.sun.jna.Memory;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;
import com.sun.jna.ptr.IntByReference;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

/** Flat Epic Online Services SDK ABI. Native calls belong on the EOS event loop. */
public final class EosNative {
    public interface Notification extends Callback {
        void invoke(Pointer data);
    }

    static final int SUCCESS = 0;
    static final int INVALID_USER = 3;
    static final int ALREADY_CONFIGURED = 15;
    static final int DUPLICATE_NOT_ALLOWED = 24;
    private static final Pattern PRODUCT_USER_ID = Pattern.compile("[0-9a-fA-F]{32}");

    private final NativeLibrary library;
    private final Map<String, Function> functions = new HashMap<>();

    EosNative(Path dll) {
        library = NativeLibrary.getInstance(dll.toAbsolutePath().toString(),
                Map.of(Library.OPTION_STRING_ENCODING, StandardCharsets.UTF_8.name()));
    }

    public Pointer pointer(String name, Object... args) {
        return function(name).invokePointer(args);
    }

    public int number(String name, Object... args) {
        return function(name).invokeInt(args);
    }

    public long longValue(String name, Object... args) {
        return function(name).invokeLong(args);
    }

    public boolean truth(String name, Object... args) {
        return number(name, args) != 0;
    }

    public void call(String name, Object... args) {
        function(name).invokeVoid(args);
    }

    public Pointer productUser(String id) {
        return validProductUser(id) ? pointer("EOS_ProductUserId_FromString", id) : null;
    }

    public String productUser(Pointer id) {
        if (id == null) return null;
        try (Memory buffer = new Memory(33)) {
            IntByReference length = new IntByReference((int) buffer.size());
            if (number("EOS_ProductUserId_ToString", id, buffer, length) != SUCCESS) return null;
            String value = buffer.getString(0, StandardCharsets.UTF_8.name());
            return validProductUser(value) ? value : null;
        }
    }

    public static boolean validProductUser(String id) {
        return id != null && PRODUCT_USER_ID.matcher(id).matches();
    }

    String resultName(int result) {
        Pointer name = pointer("EOS_EResult_ToString", result);
        return name == null ? Integer.toString(result) : name.getString(0);
    }

    static Memory options(int size, int version) {
        Memory options = new Memory(size);
        options.clear();
        options.setInt(0, version);
        return options;
    }

    static Memory utf8(String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        Memory string = new Memory(bytes.length + 1L);
        string.write(0, bytes, 0, bytes.length);
        string.setByte(bytes.length, (byte) 0);
        return string;
    }

    private Function function(String name) {
        return functions.computeIfAbsent(name, library::getFunction);
    }
}
