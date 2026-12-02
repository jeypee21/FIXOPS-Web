
const setup2FAButton = document.getElementById("setup2FAButton");
const setupArea = document.getElementById("twoFactorSetupArea");
const statusBadge = document.getElementById("twoFactorStatus");
const secretDisplay = document.getElementById("twoFactorSecret");
const qrContainer = document.getElementById("twoFactorQRCode");
const verifyForm = document.getElementById("verify2FAForm");
const codeInput = document.getElementById("twoFactorCode");
const message = document.getElementById("twoFactorMessage");

setup2FAButton.addEventListener("click", async () => {
    message.textContent = "";

    try {
        const response = await fetch("/api/2fa/setup", {
            method: "POST"
        });

        const data = await response.json();

        if (!response.ok) {
            throw new Error(data.error || "Unable to start 2FA setup");
        }

        setupArea.style.display = "block";
        secretDisplay.textContent = data.secret;

        qrContainer.innerHTML = "";

        new QRCode(qrContainer, {
            text: data.otpUrl,
            width: 200,
            height: 200
        });

        message.textContent = "Scan the QR code using your authenticator app.";

    } catch (error) {
        message.textContent = error.message;
    }
});

verifyForm.addEventListener("submit", async (event) => {
    event.preventDefault();

    try {
        const response = await fetch("/api/2fa/verify-setup", {
            method: "POST",
            headers: {
                "Content-Type": "application/json"
            },
            body: JSON.stringify({
                code: codeInput.value.trim()
            })
        });

        const data = await response.json();

        if (!response.ok) {
            throw new Error(data.error || "Verification failed");
        }

        statusBadge.textContent = "Enabled";
        statusBadge.style.background = "#d1fae5";
        statusBadge.style.color = "#065f46";

        setupArea.style.display = "none";
        setup2FAButton.disabled = true;

        message.textContent = data.message;

    } catch (error) {
        message.textContent = error.message;
        codeInput.value = "";
        codeInput.focus();
    }
});

// ---------- LOAD 2FA STATUS ----------
async function load2FAStatus() {
    try {
        const response = await fetch("/api/2fa/status");
        const data = await response.json();

        if (!response.ok) {
            throw new Error(data.error || "Unable to load 2FA status");
        }

        if (data.enabled) {
            statusBadge.textContent = "Enabled";
            statusBadge.style.background = "#d1fae5";
            statusBadge.style.color = "#065f46";

            setup2FAButton.style.display = "none";
            setupArea.style.display = "none";
        } else {
            statusBadge.textContent = "Not Enabled";
            statusBadge.style.background = "#fff3cd";
            statusBadge.style.color = "#856404";

            setup2FAButton.style.display = "inline-block";
            setup2FAButton.disabled = false;
        }

    } catch (error) {
        message.textContent = error.message;
    }
}

// Check status when page loads
load2FAStatus();