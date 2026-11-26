import { createClient } from "https://esm.sh/@supabase/supabase-js@2"

const VERCEL_BASE = "https://mysoshaven.vercel.app/verify.html"

function redirectTo(success: boolean, title: string, message: string): Response {
  const params = new URLSearchParams({
    status:  success ? "success" : "error",
    title,
    message,
  })
  return new Response(null, {
    status: 302,
    headers: { Location: `${VERCEL_BASE}?${params.toString()}` },
  })
}

Deno.serve(async (req) => {
  const url   = new URL(req.url)
  const token = url.searchParams.get("token")

  if (!token) {
    return redirectTo(false, "Invalid Link", "The verification link is missing a token.")
  }

  const supabase = createClient(
    Deno.env.get("SUPABASE_URL") ?? "",
    Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? ""
  )

  const { data: users, error: fetchError } = await supabase
    .from("users")
    .select("email, is_verified")
    .eq("verification_token", token)
    .limit(1)

  if (fetchError || !users || users.length === 0) {
    return redirectTo(false, "Link Expired", "This verification link is invalid or has already been used. Please request a new one from the app.")
  }

  if (users[0].is_verified === true) {
    return redirectTo(true, "Already Verified", "Your email has already been verified. You can log in to MySOS Haven.")
  }

  const { error: updateError } = await supabase
    .from("users")
    .update({ is_verified: true })
    .eq("verification_token", token)

  if (updateError) {
    return redirectTo(false, "Verification Failed", "Something went wrong while verifying your email. Please try again.")
  }

  return redirectTo(true, "Email Verified!", "Your email has been verified successfully. Go back to the MySOS Haven app and tap \"I've Verified My Email\" to log in.")
})
