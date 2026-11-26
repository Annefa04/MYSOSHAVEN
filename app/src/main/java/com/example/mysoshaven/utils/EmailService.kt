package com.example.mysoshaven.utils

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Properties
import javax.mail.Authenticator
import javax.mail.Message
import javax.mail.PasswordAuthentication
import javax.mail.Session
import javax.mail.Transport
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeMessage

object EmailService {
    private const val SMTP_HOST = "smtp.gmail.com"
    private const val SMTP_PORT = "587"
    private const val SENDER_EMAIL = "lokmannurhaifa@gmail.com"
    private const val SENDER_PASSWORD = "fnyf zxds amdj sfad"

    private fun createSession(): Session {
        val props = Properties().apply {
            put("mail.smtp.auth", "true")
            put("mail.smtp.starttls.enable", "true")
            put("mail.smtp.host", SMTP_HOST)
            put("mail.smtp.port", SMTP_PORT)
            put("mail.smtp.ssl.trust", SMTP_HOST)
        }
        return Session.getInstance(props, object : Authenticator() {
            override fun getPasswordAuthentication() =
                PasswordAuthentication(SENDER_EMAIL, SENDER_PASSWORD)
        })
    }

    suspend fun sendHtmlEmail(to: String, subject: String, htmlBody: String): Result<Unit> {
        return withContext(Dispatchers.IO) {
            try {
                val message = MimeMessage(createSession()).apply {
                    setFrom(InternetAddress(SENDER_EMAIL, "MySOS Haven"))
                    setRecipients(Message.RecipientType.TO, InternetAddress.parse(to))
                    setSubject(subject)
                    setContent(htmlBody, "text/html; charset=utf-8")
                }
                Transport.send(message)
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    suspend fun sendEmail(to: String, subject: String, body: String): Result<Unit> {
        return withContext(Dispatchers.IO) {
            try {
                val message = MimeMessage(createSession()).apply {
                    setFrom(InternetAddress(SENDER_EMAIL, "MySOS Haven"))
                    setRecipients(Message.RecipientType.TO, InternetAddress.parse(to))
                    setSubject(subject)
                    setText(body)
                }
                Transport.send(message)
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    }

    fun buildVerificationEmailHtml(firstName: String, verificationLink: String): String = """
        <!DOCTYPE html>
        <html>
        <body style="margin:0;padding:0;background-color:#f5f5f5;font-family:Arial,sans-serif;">
          <div style="max-width:600px;margin:40px auto;background:#ffffff;border-radius:16px;overflow:hidden;box-shadow:0 2px 8px rgba(0,0,0,0.08);">
            <div style="background:#6B4EFF;padding:32px;text-align:center;">
              <h1 style="color:#ffffff;margin:0;font-size:26px;letter-spacing:1px;">MySOS Haven</h1>
              <p style="color:rgba(255,255,255,0.80);margin:8px 0 0 0;font-size:13px;">Your Personal Safety Companion</p>
            </div>
            <div style="padding:40px 32px;">
              <h2 style="color:#1a1a1a;margin:0 0 20px 0;font-size:22px;">Verify Your Email Address</h2>
              <p style="color:#555;line-height:1.7;margin:0 0 8px 0;">Hi <strong>$firstName</strong>,</p>
              <p style="color:#555;line-height:1.7;margin:0 0 28px 0;">
                Thank you for signing up for MySOS Haven! To complete your registration and start using the app,
                please verify your email address by clicking the button below.
              </p>
              <div style="text-align:center;margin:36px 0;">
                <a href="$verificationLink"
                   style="background:#6B4EFF;color:#ffffff;padding:16px 48px;border-radius:10px;
                          text-decoration:none;font-weight:bold;font-size:16px;display:inline-block;
                          letter-spacing:0.5px;">
                  ✓ &nbsp;Verify My Email
                </a>
              </div>
              <p style="color:#888;font-size:13px;line-height:1.6;margin:0 0 8px 0;">
                If the button doesn't work, copy and paste this link into your browser:
              </p>
              <p style="color:#6B4EFF;font-size:12px;word-break:break-all;margin:0 0 28px 0;">
                $verificationLink
              </p>
              <div style="background:#fff8e1;border-left:4px solid #FFC107;padding:14px 16px;border-radius:4px;margin-bottom:24px;">
                <p style="color:#7d6608;font-size:13px;margin:0;">
                  ⏰ &nbsp;This link will expire in <strong>48 hours</strong>.
                </p>
              </div>
              <hr style="border:none;border-top:1px solid #eee;margin:0 0 20px 0;">
              <p style="color:#aaa;font-size:12px;line-height:1.6;margin:0;">
                If you did not create a MySOS Haven account, you can safely ignore this email.
                Someone may have entered your email address by mistake.
              </p>
            </div>
            <div style="background:#f9f9f9;padding:16px 32px;text-align:center;border-top:1px solid #eee;">
              <p style="color:#bbb;font-size:11px;margin:0;">© 2024 MySOS Haven · All rights reserved</p>
            </div>
          </div>
        </body>
        </html>
    """.trimIndent()

    fun buildOtpEmailBody(purpose: String, otp: String): String = """
        Hello,

        Your MySOS Haven $purpose code is:

            $otp

        This code expires in 5 minutes. Do not share it with anyone.

        If you did not request this, please ignore this email.

        — MySOS Haven Team
    """.trimIndent()
}
