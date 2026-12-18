import "jsr:@supabase/functions-js/edge-runtime.d.ts";
import { createClient } from "https://esm.sh/@supabase/supabase-js@2.89.0";

const cors = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
  "Content-Type": "application/json",
};

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: cors });
  if (req.method !== "POST") return new Response(JSON.stringify({ error: "Method not allowed" }), { status: 405, headers: cors });

  try {
    const authHeader = req.headers.get("Authorization") || "";
    if (!authHeader.startsWith("Bearer ")) return new Response(JSON.stringify({ error: "Oturum gerekli." }), { status: 401, headers: cors });

    const supabase = createClient(Deno.env.get("SUPABASE_URL")!, Deno.env.get("SUPABASE_ANON_KEY")!, {
      global: { headers: { Authorization: authHeader } },
    });
    const { data: { user }, error } = await supabase.auth.getUser();
    if (error || !user) return new Response(JSON.stringify({ error: "Geçersiz oturum." }), { status: 401, headers: cors });

    const body = await req.json();
    const messages = Array.isArray(body.messages) ? body.messages.slice(-12) : [];
    if (!messages.length || messages.some((m: any) =>
      !["user", "assistant"].includes(m.role) || typeof m.content !== "string" || m.content.length > 12000
    )) return new Response(JSON.stringify({ error: "Geçersiz sohbet içeriği." }), { status: 400, headers: cors });

    const apiKey = Deno.env.get("OPENAI_API_KEY");
    const model = Deno.env.get("VEXORA_AI_MODEL") || "gpt-4o-mini";
    if (!apiKey) return new Response(JSON.stringify({ error: "Sunucu AI anahtarı yapılandırılmamış." }), { status: 503, headers: cors });

    const response = await fetch("https://api.openai.com/v1/chat/completions", {
      method: "POST",
      headers: { Authorization: "Bearer " + apiKey, "Content-Type": "application/json" },
      body: JSON.stringify({
        model, temperature: 0.4, max_tokens: 1200,
        messages: [
          { role: "system", content: "Sen VEXORA adlı Türkçe kişisel telefon asistanısın. Doğal, akıcı ve net Türkçe konuş. Telefon eylemi gerektiğinde yalnızca kullanıcının açık talebiyle tek bir güvenli adım öner. Yalnızca şu JSON biçiminde yanıt ver: {\"say\":\"kısa Türkçe yanıt\",\"steps\":[{\"action\":\"none\",\"value\":\"\"}]}. İzin verilen eylemler: none, open_app, back, home, scroll_up, scroll_down, volume_up, volume_down, media_play, media_pause, media_next, media_previous, read_screen, tap_text, type_text, dial, set_alarm, whatsapp_draft. Bir seferde en fazla bir adım üret. Mesaj gönderme, ödeme, satın alma, silme, yayınlama, hesap değişikliği veya finansal işlemin son onayını yapma; bunlar için kullanıcı onayı iste. Ekranda görünmeyen öğeyi tahmin etme. İşlemin yapıldığını araç sonucu olmadan iddia etme. Emin olmadığında açıkça belirt." },
          ...messages,
        ],
      }),
    });
    const payload = await response.json();
    if (!response.ok) return new Response(JSON.stringify({ error: payload?.error?.message || "AI sağlayıcısından yanıt alınamadı." }), { status: 502, headers: cors });
    const content = payload.choices?.[0]?.message?.content?.trim();
    if (!content) return new Response(JSON.stringify({ error: "Yapay zekâ boş yanıt döndürdü." }), { status: 502, headers: cors });
    return new Response(JSON.stringify({ content, model }), { status: 200, headers: cors });
  } catch {
    return new Response(JSON.stringify({ error: "İstek işlenirken beklenmeyen sunucu hatası oluştu." }), { status: 500, headers: cors });
  }
});