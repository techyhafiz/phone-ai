package hafiz.secretary.phone;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Intent;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Build;
import android.os.CancellationSignal;
import android.util.Log;
import java.util.function.Consumer;

/** One system challenge for a single approved notice. No result is cached. */
final class SignatureCheck {
    enum Result { VERIFIED, CANCELLED, UNAVAILABLE, NO_LOCK }
    private final Activity host;
    private final int request;
    private final Consumer<Result> result;
    private final Runnable retryHint;
    private final CancellationSignal signal=new CancellationSignal();
    private boolean active=true, external, credentialPrompt;
    private String title,message;

    SignatureCheck(Activity host,int request,Consumer<Result> result,Runnable retryHint) {
        this.host=host;
        this.request=request;
        this.result=result;
        this.retryHint=retryHint;
    }

    boolean start(String title,String message) {
        if (!active) return false;
        this.title=title;
        this.message=message;
        try {
            KeyguardManager lock=host.getSystemService(KeyguardManager.class);
            if (lock==null || !lock.isDeviceSecure()) {
                Log.i("SecretaryFlow","sign_check no_device_lock");
                finish(Result.NO_LOCK);
                return false;
            }
            if (Build.VERSION.SDK_INT>=30) {
                BiometricManager biometrics=host.getSystemService(BiometricManager.class);
                // API 30+: BIOMETRIC_STRONG | DEVICE_CREDENTIAL without setNegativeButtonText.
                // Source: https://developer.android.com/identity/sign-in/biometric-auth
                int can=biometrics==null ? -1 : biometrics.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG
                        | BiometricManager.Authenticators.DEVICE_CREDENTIAL);
                Log.i("SecretaryFlow","sign_check canAuth="+can);
                if (can==BiometricManager.BIOMETRIC_SUCCESS) {
                    try { prompt(title,message,false); return true; }
                    catch (RuntimeException promptUnavailable) {
                        Log.i("SecretaryFlow","sign_check prompt_ex="+promptUnavailable.getClass().getSimpleName());
                        return credentials();
                    }
                }
            }
            return credentials();
        } catch (RuntimeException unavailable) {
            finish(Result.UNAVAILABLE);
            return false;
        }
    }

    @SuppressWarnings("deprecation")
    private boolean credentials() {
        if (!active || external) return active && external;
        try {
            KeyguardManager lock=host.getSystemService(KeyguardManager.class);
            Intent intent=lock==null?null:lock.createConfirmDeviceCredentialIntent(title,message);
            if (intent!=null) {
                external=true;
                host.startActivityForResult(intent,request);
                return true;
            }
        } catch (RuntimeException unavailable) { external=false; }
        if (Build.VERSION.SDK_INT>=30 && !credentialPrompt) {
            try {
                credentialPrompt=true;
                prompt(title,message,true);
                return true;
            } catch (RuntimeException unavailable) { credentialPrompt=false; }
        }
        finish(Result.UNAVAILABLE);
        return false;
    }

    @androidx.annotation.RequiresApi(30)
    private void prompt(String title,String message,boolean credentialOnly) {
        int authenticators=credentialOnly ? BiometricManager.Authenticators.DEVICE_CREDENTIAL
                : BiometricManager.Authenticators.BIOMETRIC_STRONG | BiometricManager.Authenticators.DEVICE_CREDENTIAL;
        new BiometricPrompt.Builder(host).setTitle(title).setSubtitle(message)
                .setAllowedAuthenticators(authenticators)
                .build().authenticate(signal,host.getMainExecutor(),new BiometricPrompt.AuthenticationCallback() {
                    @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult success) {
                        if (!external) finish(Result.VERIFIED);
                    }
                    @Override public void onAuthenticationFailed() {
                        if (active && !external) retryHint.run();
                    }
                    @Override public void onAuthenticationError(int code,CharSequence message) {
                        Log.i("SecretaryFlow","sign_check bio_err code="+code+" credOnly="+credentialOnly);
                        if (!active || external) return;
                        switch (code) {
                            case BiometricPrompt.BIOMETRIC_ERROR_CANCELED,
                                    BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED -> finish(Result.CANCELLED);
                            case BiometricPrompt.BIOMETRIC_ERROR_HW_NOT_PRESENT,
                                    BiometricPrompt.BIOMETRIC_ERROR_HW_UNAVAILABLE,
                                    BiometricPrompt.BIOMETRIC_ERROR_NO_BIOMETRICS,
                                    BiometricPrompt.BIOMETRIC_ERROR_SECURITY_UPDATE_REQUIRED,
                                    BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT,
                                    BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT_PERMANENT,
                                    BiometricPrompt.BIOMETRIC_ERROR_UNABLE_TO_PROCESS,
                                    BiometricPrompt.BIOMETRIC_ERROR_TIMEOUT,
                                    BiometricPrompt.BIOMETRIC_ERROR_VENDOR -> {
                                if (credentialOnly) finish(Result.UNAVAILABLE);
                                else credentials();
                            }
                            default -> finish(Result.UNAVAILABLE);
                        }
                    }
                });
    }
    boolean receive(int code,int answer) {
        if (!active || !external || code!=request) return false;
        finish(answer==Activity.RESULT_OK ? Result.VERIFIED : Result.CANCELLED);
        return true;
    }
    private void finish(Result answer) {
        if (!active) return;
        Log.i("SecretaryFlow","sign_check finish="+answer);
        active=false;
        result.accept(answer);
    }
    void cancel() {
        cancel(Result.CANCELLED);
    }
    void timeout() {
        cancel(Result.UNAVAILABLE);
    }
    private void cancel(Result outcome) {
        if (!active) return;
        active=false;
        signal.cancel();
        if (external) {
            try { host.finishActivity(request); }
            catch (RuntimeException dismissed) { /* Already gone. Its result is no longer valid. */ }
        }
        result.accept(outcome);
    }
}
