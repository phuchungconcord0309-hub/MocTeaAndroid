import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type, x-moc-hook-secret",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

function base64url(input: string | Uint8Array): string {
  const bytes = typeof input === "string" ? new TextEncoder().encode(input) : input;
  let binary = "";
  for (const b of bytes) binary += String.fromCharCode(b);
  return btoa(binary).replace(/=/g, "").replace(/\+/g, "-").replace(/\//g, "_");
}

function pemToBytes(pem: string): Uint8Array {
  const body = pem.replace(/-----BEGIN PRIVATE KEY-----|-----END PRIVATE KEY-----|\s/g, "");
  const binary = atob(body);
  return Uint8Array.from(binary, c => c.charCodeAt(0));
}

async function getFirebaseAccessToken(serviceAccount: any): Promise<string> {
  const now = Math.floor(Date.now() / 1000);
  const header = base64url(JSON.stringify({ alg: "RS256", typ: "JWT" }));
  const claims = base64url(JSON.stringify({
    iss: serviceAccount.client_email,
    scope: "https://www.googleapis.com/auth/firebase.messaging",
    aud: "https://oauth2.googleapis.com/token",
    iat: now,
    exp: now + 3600,
  }));
  const unsigned = header + "." + claims;
  const key = await crypto.subtle.importKey(
    "pkcs8",
    pemToBytes(serviceAccount.private_key),
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["sign"],
  );
  const signature = await crypto.subtle.sign(
    "RSASSA-PKCS1-v1_5",
    key,
    new TextEncoder().encode(unsigned),
  );
  const assertion = unsigned + "." + base64url(new Uint8Array(signature));
  const response = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion,
    }),
  });
  const data = await response.json();
  if (!response.ok || !data.access_token) throw new Error("Không lấy được quyền gửi Firebase: " + JSON.stringify(data));
  return data.access_token;
}

Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response("ok", { headers: corsHeaders });
  if (req.method !== "POST") return new Response("Method not allowed", { status: 405, headers: corsHeaders });

  try {
    const supabaseUrl = Deno.env.get("SUPABASE_URL")!;
    const serviceRole = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
    const supabase = createClient(supabaseUrl, serviceRole, { auth: { persistSession: false } });
    const body = await req.json();

    if (body.action === "register") {
      const pin = String(body.pin || "");
      const token = String(body.token || "");
      if (!/^\d{4}$/.test(pin) || token.length < 50 || token.length > 4096) {
        return Response.json({ success: false, message: "Thông tin đăng ký không hợp lệ." }, { status: 400, headers: corsHeaders });
      }
      const { data: pinResult, error: pinError } = await supabase.rpc("moc_view_orders_with_pin", { p_pin: pin });
      if (pinError || pinResult?.success !== true) {
        return Response.json({ success: false, message: pinResult?.message || "Mã PIN quản lý không đúng." }, { status: 401, headers: corsHeaders });
      }
      const { error } = await supabase.from("moc_push_devices").upsert(
        { token, last_seen_at: new Date().toISOString() },
        { onConflict: "token" },
      );
      if (error) throw error;
      return Response.json({ success: true, message: "Đã đăng ký điện thoại quản lý." }, { headers: corsHeaders });
    }

    if (body.action === "send") {
      const expected = Deno.env.get("MOC_PUSH_HOOK_SECRET") || "";
      const supplied = req.headers.get("x-moc-hook-secret") || "";
      if (!expected || supplied !== expected) {
        return Response.json({ success: false, message: "Hook secret không hợp lệ." }, { status: 401, headers: corsHeaders });
      }
      const order = body.order || {};
      const code = String(order.public_order_code || order.order_code || "Đơn mới");
      const total = Number(order.total_amount || 0).toLocaleString("vi-VN");
      const { data: devices, error } = await supabase.from("moc_push_devices").select("token");
      if (error) throw error;
      if (!devices?.length) return Response.json({ success: true, sent: 0, message: "Chưa có điện thoại quản lý đăng ký." }, { headers: corsHeaders });

      const rawAccount = Deno.env.get("FIREBASE_SERVICE_ACCOUNT_JSON") || "";
      if (!rawAccount) throw new Error("Thiếu FIREBASE_SERVICE_ACCOUNT_JSON.");
      const account = JSON.parse(rawAccount);
      const accessToken = await getFirebaseAccessToken(account);
      let sent = 0;
      const staleTokens: string[] = [];
      for (const device of devices) {
        const response = await fetch(
          `https://fcm.googleapis.com/v1/projects/${account.project_id}/messages:send`,
          {
            method: "POST",
            headers: { "Authorization": "Bearer " + accessToken, "Content-Type": "application/json" },
            body: JSON.stringify({
              message: {
                token: device.token,
                notification: {
                  title: "Mộc Tea có đơn mới!",
                  body: code + " · " + total + "đ",
                },
                android: { priority: "HIGH", notification: { channel_id: "moctea_orders", sound: "default" } },
                data: { type: "new_order", order_code: code },
              },
            }),
          },
        );
        const result = await response.json().catch(() => ({}));
        if (response.ok) sent++;
        else if (result?.error?.details?.some((d: any) => d.errorCode === "UNREGISTERED") || result?.error?.status === "NOT_FOUND") {
          staleTokens.push(device.token);
        } else {
          console.error("FCM send failed", response.status, result);
        }
      }
      if (staleTokens.length) await supabase.from("moc_push_devices").delete().in("token", staleTokens);
      return Response.json({ success: true, sent, stale: staleTokens.length }, { headers: corsHeaders });
    }

    return Response.json({ success: false, message: "Action không được hỗ trợ." }, { status: 400, headers: corsHeaders });
  } catch (error) {
    console.error(error);
    return Response.json({ success: false, message: error instanceof Error ? error.message : "Lỗi máy chủ." }, { status: 500, headers: corsHeaders });
  }
});
