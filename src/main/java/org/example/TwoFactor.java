package org.example;

import dev.samstevens.totp.secret.DefaultSecretGenerator;
import dev.samstevens.totp.code.CodeGenerator;
import dev.samstevens.totp.code.DefaultCodeGenerator;
import dev.samstevens.totp.code.CodeVerifier;
import dev.samstevens.totp.code.DefaultCodeVerifier;
import dev.samstevens.totp.time.SystemTimeProvider;

public class TwoFactor {

    // Generate a new secret for authenticator app
    public static String generateSecret() {
        DefaultSecretGenerator generator =
                new DefaultSecretGenerator();

        return generator.generate();
    }

    // Verify the 6-digit authenticator code
    public static boolean verifyCode(String secret, String code) {
        if (secret == null || code == null ||
                !code.matches("\\d{6}")) {
            return false;
        }

        CodeGenerator codeGenerator =
                new DefaultCodeGenerator();

        CodeVerifier verifier =
                new DefaultCodeVerifier(
                        codeGenerator,
                        new SystemTimeProvider()
                );

        return verifier.isValidCode(secret, code);
    }
}
