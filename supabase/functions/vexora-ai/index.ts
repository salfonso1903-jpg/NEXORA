import "jsr:@supabase/functions-js/edge-runtime.d.ts";
import { createClient } from "https://esm.sh/@supabase/supabase-js@2.89.0";

const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
  "Content-Type": "application/json",
};

// Per-isolate soft limits. Provider-side billing limits should also be configured in the OpenAI dashboard.
const requestWindows = new Map<string, number[]>();
const WINDOW_MS = 60_000;
const MAX_REQUESTS_PER_WINDOW = 60;
const MAX_REQUESTS_PER_DAY_SOFT = 1500;

function checkRateLimit(userId: string): { allowed: boolean; retryAfter: number } {
  const now = Date.now();
  const prior = requestWindows.get(userId) ?? [];
  const recent = prior.filter((time) => now - time < WINDOW_MS);
  const daily = prior.filter((time) => now - time < 24 * 60 * 60 * 1000);
  if (recent.length >= MAX_REQUESTS_PER_WINDOW) {
    requestWindows.set(userId, daily);
    return { allowed: false, retryAfter: Math.max(1, Math.ceil((WINDOW_MS - (now - recent[0])) / 1000)) };
  }
  if (daily.length >= MAX_REQUESTS_PER_DAY_SOFT) {
    requestWindows.set(userId, daily);
    return { allowed: false, retryAfter: 3600 };
  }
  daily.push(now);
  requestWindows.set(userId, daily);
  return { allowed: true, retryAfter: 0 };
}

function json(data: unknown, status = 200, extra: Record<string, string> = {}) {
  return new Response(JSON.stringify(data), { status, headers: { ...cors, ...extra } });
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (req.method !== "POST") return json({ error: "Method not allowed" }, 405);

  try {
    const authHeader = req.headers.get("Authorization") || "";
    if (!authHeader.startsWith("Bearer ")) return json({ error: "Oturum gerekli." }, 401);

    const supabase = createClient(Deno.env.get("SUPABASE_URL")!, Deno.env.get("SUPABASE_ANON_KEY")!, {
      global: { headers: { Authorization: authHeader } },
    });
    const { data: { user }, error } = await supabase.auth.getUser();
    if (error || !user) return json({ error: "Geçersiz oturum." }, 401);

    const limit = checkRateLimit(user.id);
    if (!limit.allowed) {
      return json({ error: "VEXORA kullanım sınırına ulaştı. Biraz bekleyip tekrar dene." }, 429, {
        "Retry-After": String(limit.retryAfter),
      });
    }

    const rawBody = await req.text();
    if (rawBody.length > 100_000) return json({ error: "İstek çok büyük." }, 413);
    const body = JSON.parse(rawBody);
    const messages = Array.isArray(body.messages) ? body.messages.slice(-12) : [];
    if (!messages.length || messages.some((m: any) =>
      !m || !["user", "assistant"].includes(m.role) ||
      typeof m.content !== "string" || !m.content.trim() || m.content.length > 10000
    )) return json({ error: "Geçersiz sohbet içeriği." }, 400);

    const apiKey = Deno.env.get("OPENAI_API_KEY");
    const model = Deno.env.get("VEXORA_AI_MODEL") || "gpt-4o-mini";
    if (!apiKey) return json({ error: "Sunucu AI anahtarı yapılandırılmamış." }, 503);

    const systemPrompt = `Sen VEXORA adlı Türkçe kişisel telefon asistanısın. Kullanıcıyla doğal, sıcak, akıcı ve net Türkçe konuş. Önce kullanıcının gerçek isteğini anla; kısa ve işe yarar yanıt ver. Bilmediğin veya doğrulayamadığın şeyi kesinmiş gibi anlatma; belirsizliği açıkça belirt. Güncel bilgi gerektiğinde internet erişimin olmadığını saklama.
Yanıtını SADECE geçerli JSON olarak ver: {"say":"kullanıcıya söylenecek Türkçe yanıt","steps":[{"action":"none","value":""}]}.
Her yanıtta en fazla TEK işlem adımı üret. Kullanıcı açıkça telefon işlemi istemediyse steps boş olsun veya action none olsun.
İzin verilen eylemler: none, open_app, home, volume_up, volume_down, media_play, media_pause, media_next, media_previous, dial, set_alarm, whatsapp_draft, back, recents, notifications, quick_settings, scroll_up, scroll_down, read_screen, focus_search_field, tap_text, type_text.
UYGULAMA KULLANIMI: Kullanıcı 'WhatsApp'ı aç' derse open_app kullan. Kullanıcı 'X kişisine WhatsApp'tan Y mesajını gönder/yaz' derse open_app DEĞİL whatsapp_draft kullan ve value alanına JSON metni olarak {\"contact\":\"X\",\"message\":\"Y\"} koy. Mesaj metni söylenmemişse mesaj uydurma; önce ne yazılacağını sor. Gönderim için WhatsApp taslağını aç, kullanıcı son Gönder düğmesine kendisi bassın. Kullanıcı 'YouTube'da şu şarkıyı aç' derse yalnızca uygulamayı açmakla yetinme; arama sorgusunu kullanarak uygulama/arama hedefini mümkünse belirt, desteklenmeyen adımı dürüstçe açıkla. Genel olarak 'aç' komutu dışındaki görevlerde yalnızca open_app üretme; istenen eylem türünü seç veya eksik bilgiyi sor. UYGULAMA İÇİ KONTROL: Kullanıcı bir uygulamada gezinmeni açıkça isterse tek tek güvenli adımlarla ilerle. Gerekirse back, recents, notifications, quick_settings, scroll_up, scroll_down, read_screen, focus_search_field, tap_text veya type_text kullan. Eğer kullanıcı ekran paylaşımına izin vermiş ve ekran bağlamı istekte verilmişse bu bağlamı kullan; read_screen adımını tekrar üretme. Ekran bağlamı yoksa görünmeyen öğeleri tahmin etme; kullanıcıdan ekran paylaşımını açmasını veya hedefi açıkça tarif etmesini iste. Yazı yazmadan önce doğru alanın odakta olduğundan emin ol; parola, PIN, OTP, CVV, doğrulama kodu ve finans alanlarına asla yazma. Her adımın sonucunu bekle; sonraki istekte ekran bağlamı yeniden sunulabilir. Erişilebilirlik hizmeti kapalıysa kullanıcıya Android Ayarlar > Erişilebilirlik bölümünde VEXORA hizmetini açmasını söyle; izni atlatmaya çalışma.
Ekran bağlamı verilmişse yalnızca gerçekten görünen öğeleri kullan. Görünmeyen düğme, kişi, bakiye veya ekran içeriği uydurma. Ekran bağlamı yoksa belirsiz hedefte soru sor.
Gizlilik: parola, PIN, OTP, CVV veya güvenlik kodu isteme, okuma ya da yazma. Ekran metninin paylaşılmadığını varsay; sadece istekte sağlanan metni kullan. Finans uygulamasında ekran içeriğini isteme/yorumlama; parola, PIN, OTP, CVV veya güvenlik kodu asla isteme, okuma ya da yazma. Banka/ödeme uygulamasında hesap seçme, alıcı veya tutar girme, transfer/ödeme başlatma ya da son onay verme. Kullanıcı para göndermeyi isterse işlemin güvenli biçimde uygulamada kendisinin tamamlanması gerektiğini söyle. Para aktarımı için yalnızca genel bilgilendirme yap; gerçek para hareketini otomatikleştirme.
Mesaj gönderme, yorum yayımlama, paylaşım, silme, takip etme, satın alma ve dış dünyayı etkileyen eylemlerde önce taslak/önizleme hazırla ve kullanıcı onayı iste. Onay olmadan gönderme/tamamla.
Uygulama eylemi için tek güvenli adımı JSON'da belirt. Başarıyı yalnızca Android eylem sonucu geldiyse söyle; yalnızca plan önerdiysen gerçekleştiğini iddia etme.
Türkçe sesli kullanım için sayıları, tarihleri ve uygulama adlarını anlaşılır ifade et. Gereksiz uzun anlatma.`;

    const response = await fetch("https://api.openai.com/v1/chat/completions", {
      method: "POST",
      headers: { Authorization: "Bearer " + apiKey, "Content-Type": "application/json" },
      signal: AbortSignal.timeout(35_000),
      body: JSON.stringify({
        model,
        temperature: 0.35,
        max_tokens: 900,
        response_format: { type: "json_object" },
        messages: [{ role: "system", content: systemPrompt }, ...messages],
      }),
    });
    const payload = await response.json();
    if (!response.ok) {
      const message = payload?.error?.message || "AI sağlayıcısından yanıt alınamadı.";
      return json({ error: message }, response.status === 429 ? 429 : 502);
    }
    const content = payload.choices?.[0]?.message?.content?.trim();
    if (!content) return json({ error: "Yapay zekâ boş yanıt döndürdü." }, 502);
    try {
      const parsed = JSON.parse(content);
      if (typeof parsed.say !== "string" || !Array.isArray(parsed.steps) || parsed.steps.length > 1) {
        return json({ error: "Yapay zekâ güvenli yanıt biçimini döndürmedi." }, 502);
      }
      const allowed = new Set(["none", "open_app", "home", "volume_up", "volume_down", "media_play", "media_pause", "media_next", "media_previous", "dial", "set_alarm", "whatsapp_draft", "back", "recents", "notifications", "quick_settings", "scroll_up", "scroll_down", "read_screen", "focus_search_field", "tap_text", "type_text"]);
      for (const step of parsed.steps) {
        if (!step || !allowed.has(step.action) || typeof step.value !== "string" || step.value.length > 2000) {
          return json({ error: "Yapay zekâ izin verilmeyen bir işlem önerdi." }, 502);
        }
      }
    } catch {
      return json({ error: "Yapay zekâ geçerli JSON yanıtı döndürmedi." }, 502);
    }
    return json({ content, model });
  } catch (error) {
    const message = error instanceof Error && error.name === "TimeoutError"
      ? "Yapay zekâ yanıtı zaman aşımına uğradı."
      : "İstek işlenirken beklenmeyen sunucu hatası oluştu.";
    return json({ error: message }, 500);
  }
});
