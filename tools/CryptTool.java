import java.nio.file.Files;
import java.nio.file.Paths;
import java.security.SecureRandom;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** 构建期：用与 CoreBridge 相同的参数加/解密 core.dex（AES-256-GCM，输出 iv||ct） */
public class CryptTool {
    public static void main(String[] a) throws Exception {
        // enc <keyhex> <in> <out> | dec <keyhex> <in> <out>
        String mode = a[0], keyHex = a[1];
        byte[] key = new byte[16];
        for (int i = 0; i < 16; i++) key[i] = (byte) Integer.parseInt(keyHex.substring(i * 2, i * 2 + 2), 16);
        byte[] in = Files.readAllBytes(Paths.get(a[2]));
        if (mode.equals("enc")) {
            byte[] iv = new byte[12];
            new SecureRandom().nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
            byte[] ct = c.doFinal(in);
            byte[] out = new byte[12 + ct.length];
            System.arraycopy(iv, 0, out, 0, 12);
            System.arraycopy(ct, 0, out, 12, ct.length);
            Files.write(Paths.get(a[3]), out);
        } else {
            byte[] iv = new byte[12];
            System.arraycopy(in, 0, iv, 0, 12);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
            Files.write(Paths.get(a[3]), c.doFinal(in, 12, in.length - 12));
        }
    }
}
