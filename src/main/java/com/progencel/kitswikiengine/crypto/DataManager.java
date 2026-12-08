package com.progencel.kitswikiengine.crypto;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.utils.Json;

import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;

public class DataManager {

    private String appName = "KitsWikiApp";
    private boolean saveAllowed = false;
    private byte[] lastSaved;
    private final HmacSigner hmacSigner = new HmacSigner();

    public DataManager(String appName) {
        this.appName = appName;
    }

    public DataManager() {
    }

    /**
     * The recommended HMAC key is 32 bytes long and encoded in Base64.
     * The HMAC key should be stored in the environment variables.
     */
    public void setHmacKey(String key)
    {
        hmacSigner.setHmacKeyBase64(key);
    }

    private FileHandle getSaveFile()
    {
        String os = System.getProperty("os.name").toLowerCase();
        String base;

        if (os.contains("win")) {
            String appData = System.getenv("APPDATA");
            base = appData != null ? appData : System.getProperty("user.home");
        } else if (os.contains("mac")) {
            base = System.getProperty("user.home") + "/Library/Application Support";
        } else {
            String xdg = System.getenv("XDG_DATA_HOME");
            base = xdg != null ? xdg : System.getProperty("user.home") + "/.local/share";
        }

        FileHandle dir = Gdx.files.absolute(base + "/" + appName);
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return dir.child("save.json");
    }

    public synchronized <T> void save(T data)
    {
        if(!saveAllowed)
            throw new IllegalStateException("Save blocked: data not loaded.");

        try {
            if(data == null)
                throw new IllegalArgumentException("Data cannot be null.");

            String jsonText = new Json().toJson(data);
            String encrypted = AesEncryptor.encrypt(jsonText);
            String content = encrypted + "::" + hmacSigner.calculate(encrypted);

            Path path = getSaveFile().file().toPath();
            Path backup = path.resolveSibling("save.json.bak");

            byte[] current = Files.notExists(path) ? null : Files.readAllBytes(path);

            if(!Arrays.equals(current, lastSaved))
                throw new IllegalStateException("Save file changed externally.");

            if(current != null)
                atomicWrite(backup, current);

            byte[] next = content.getBytes(StandardCharsets.UTF_8);

            atomicWrite(path, next);
            lastSaved = next;

        } catch(Exception e) {
            saveAllowed = false;
            throw new IllegalStateException("Save failed.", e);
        }
    }

    public synchronized <T> T load(Class<T> clazz) throws Exception
    {
        saveAllowed = false;
        lastSaved = null;

        Path path = getSaveFile().file().toPath();

        if(Files.notExists(path))
        {
            if(!Files.notExists(path.resolveSibling("save.json.bak")))
                throw new IllegalStateException("Backup exists or cannot be accessed.");

            T data = clazz.getDeclaredConstructor().newInstance();
            saveAllowed = true;
            return data;
        }

        byte[] raw = Files.readAllBytes(path);
        String fileContent = new String(raw, StandardCharsets.UTF_8).trim();
        String[] parts = fileContent.split("::", -1);

        if(parts.length != 2)
            throw new IllegalStateException("Save file is corrupted.");

        String encryptText = parts[0];
        String savedHmac = parts[1];

        if(!hmacSigner.verify(encryptText, savedHmac))
            throw new IllegalStateException("HMAC verification failed.");

        String jsonText = AesEncryptor.deEncrypt(encryptText);
        T data = new Json().fromJson(clazz, jsonText);

        if(data == null)
            throw new IllegalStateException("Save data is null.");

        lastSaved = raw;
        saveAllowed = true;
        return data;
    }

    private void atomicWrite(Path target, byte[] content) throws IOException
    {
        Path temp = Files.createTempFile(target.getParent(), "save-", ".tmp");

        try {
            try (FileOutputStream out = new FileOutputStream(temp.toFile())) {
                out.write(content);
                out.getFD().sync();
            }

            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
