package com.unseenletter.util;

import org.jasypt.encryption.pbe.PooledPBEStringEncryptor;
import org.jasypt.encryption.pbe.config.SimpleStringPBEConfig;

public class JasyptEncryptor {

    public static String encrypt(String plaintext) {
        PooledPBEStringEncryptor encryptor = createEncryptor();
        return encryptor.encrypt(plaintext);
    }

    public static String decrypt(String ciphertext) {
        PooledPBEStringEncryptor encryptor = createEncryptor();
        return encryptor.decrypt(ciphertext);
    }

    private static PooledPBEStringEncryptor createEncryptor() {
        String password = System.getenv("JASYPT_PASSWORD");
        if (password == null || password.isEmpty()) {
            throw new IllegalStateException("JASYPT_PASSWORD environment variable is not set");
        }
        PooledPBEStringEncryptor encryptor = new PooledPBEStringEncryptor();
        SimpleStringPBEConfig config = new SimpleStringPBEConfig();
        config.setPassword(password);
        config.setAlgorithm("PBEWITHHMACSHA512ANDAES_256");
        config.setKeyObtentionIterations("1000");
        config.setPoolSize("1");
        config.setProviderName("SunJCE");
        config.setSaltGeneratorClassName("org.jasypt.salt.RandomSaltGenerator");
        config.setIvGeneratorClassName("org.jasypt.iv.RandomIvGenerator");
        config.setStringOutputType("base64");
        encryptor.setConfig(config);
        return encryptor;
    }

    public static void main(String[] args) {
        if (args.length < 2) {
            System.out.println("Usage: JASYPT_PASSWORD=your_password java JasyptEncryptor <encrypt|decrypt> <value>");
            return;
        }

        String action = args[0];
        String value = args[1];

        if ("encrypt".equals(action)) {
            System.out.println("Encrypted: " + encrypt(value));
        } else if ("decrypt".equals(action)) {
            System.out.println("Decrypted: " + decrypt(value));
        } else {
            System.out.println("Unknown action: " + action);
        }
    }
}
