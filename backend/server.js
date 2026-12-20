import express from "express";
import helmet from "helmet";
import rateLimit from "express-rate-limit";

const app = express();
const port = Number(process.env.PORT || 3000);
const maxAttachmentBytes = 8 * 1024 * 1024;
const supportedImageTypes = new Set(["image/jpeg", "image/png", "image/gif", "image/webp"]);

app.use(helmet());
app.use(express.json({ limit: "11mb" }));
app.use(rateLimit({
    windowMs: 60_000,
    limit: 20,
    standardHeaders: true,
    legacyHeaders: false
}));

const key = process.env.OPENAI_API_KEY;
const model = process.env.OPENAI_MODEL || "gpt-4.1-mini";
const systemPrompt = process.env.OPENAI_SYSTEM_PROMPT ||
    "You are ZAHRA AI, a helpful Persian-language learning assistant. Reply in Persian unless the user asks otherwise.";
if (systemPrompt.length > 10_000) {
    throw new Error("OPENAI_SYSTEM_PROMPT must be 10,000 characters or fewer");
}

app.get("/health", (_req, res) => {
    res.json({ ok: true });
});

app.post("/api/chat", async (req, res) => {
    if (!key) {
        return res.status(503).json({ error: "AI server is not configured" });
    }

    const messages = req.body?.messages;
    if (!Array.isArray(messages) || messages.length === 0 || messages.length > 20) {
        return res.status(400).json({ error: "messages must contain between 1 and 20 items" });
    }

    for (const message of messages) {
        if (
            !message ||
            !["user", "assistant"].includes(message.role) ||
            typeof message.content !== "string" ||
            message.content.length > 40_000
        ) {
            return res.status(400).json({ error: "Invalid message" });
        }
    }

    let input = [
        { role: "system", content: systemPrompt },
        ...messages.map(({ role, content }) => ({ role, content }))
    ];
    const attachment = req.body?.attachment;
    if (attachment !== undefined) {
        if (messages.at(-1).role !== "user") {
            return res.status(400).json({ error: "Attachments must belong to the latest user message" });
        }
        if (
            !attachment ||
            typeof attachment.name !== "string" ||
            typeof attachment.mimeType !== "string" ||
            typeof attachment.dataBase64 !== "string"
        ) {
            return res.status(400).json({ error: "Invalid attachment" });
        }

        const filename = attachment.name.replace(/[\\/\u0000-\u001f]/g, "_").slice(0, 120) || "attachment";
        const mimeType = attachment.mimeType.toLowerCase();
        const data = attachment.dataBase64;
        if (data.length > Math.ceil(maxAttachmentBytes * 4 / 3) + 4) {
            return res.status(413).json({ error: "Attachment exceeds the 8 MB limit" });
        }
        const bytes = Buffer.from(data, "base64");
        if (bytes.length === 0 || bytes.length > maxAttachmentBytes || bytes.toString("base64") !== data) {
            return res.status(400).json({ error: "Invalid or oversized base64 attachment" });
        }

        const parts = [{ type: "input_text", text: messages.at(-1).content }];
        if (supportedImageTypes.has(mimeType)) {
            parts.push({ type: "input_image", image_url: `data:${mimeType};base64,${data}` });
        } else if (mimeType === "application/pdf") {
            parts.push({ type: "input_file", filename, file_data: `data:application/pdf;base64,${data}` });
        } else {
            return res.status(415).json({ error: "Only PDF and common image attachments are supported" });
        }

        input[input.length - 1] = { role: "user", content: parts };
    }

    try {
        const upstream = await fetch("https://api.openai.com/v1/responses", {
            method: "POST",
            headers: {
                Authorization: `Bearer ${key}`,
                "Content-Type": "application/json"
            },
            body: JSON.stringify({ model, input }),
            signal: AbortSignal.timeout(90_000)
        });
        const result = await upstream.json();
        if (!upstream.ok) {
            console.error("OpenAI request failed:", upstream.status, result?.error?.message || "unknown error");
            return res.status(502).json({ error: "The AI service could not complete the request" });
        }

        const reply = typeof result.output_text === "string" ? result.output_text : "";
        if (!reply) {
            return res.status(502).json({ error: "The AI service returned no text" });
        }
        return res.json({ reply });
    } catch (error) {
        console.error("Chat request failed:", error.message);
        return res.status(502).json({ error: "Unable to reach the AI service" });
    }
});

app.listen(port, () => {
    console.log(`ZAHRA AI backend listening on port ${port}`);
});
