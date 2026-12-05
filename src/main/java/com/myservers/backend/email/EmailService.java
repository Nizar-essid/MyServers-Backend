package com.myservers.backend.email;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import lombok.RequiredArgsConstructor;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;

@RequiredArgsConstructor
@Service
public class EmailService {

    private static final String FROM = "support@e-satstore.com";

    private final JavaMailSender mailSender;
    private final TemplateEngine templateEngine;

    public void sendEmail(String to, String subject, String body) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setTo(to);
        message.setSubject(subject);
        message.setText(body);
        message.setFrom(FROM);
        mailSender.send(message);
    }

    public void sendHtmlEmail(String to, String subject, String template, Context context) throws MessagingException {
        MimeMessage mimeMessage = mailSender.createMimeMessage();
        MimeMessageHelper helper = new MimeMessageHelper(mimeMessage, true, StandardCharsets.UTF_8.name());
        helper.setTo(to);
        helper.setSubject(subject);
        helper.setFrom(FROM);
        helper.setText(templateEngine.process(template, context), true);
        mailSender.send(mimeMessage);
    }

    /**
     * The link to choose a password: after an administrator created the account ({@code setup}) or
     * after "forgot password". French and English, as the app. The password itself is never e-mailed.
     */
    public void sendPasswordLinkEmail(String email, String firstname, boolean setup, boolean twoFactor, String link,
                                      LocalDateTime expiresAt) throws MessagingException {
        String subject = setup
                ? "Bienvenue sur E-SatStore : choisissez votre mot de passe / Welcome: choose your password"
                : "Réinitialisation du mot de passe / Password reset";
        Context context = new Context();
        context.setVariable("subject", subject);
        context.setVariable("setup", setup);
        context.setVariable("twoFactorNote", twoFactor);
        context.setVariable("name", firstname == null ? "" : firstname.trim());
        context.setVariable("email", email);
        context.setVariable("link", link);
        long hours = Math.max(1, Math.round(Duration.between(LocalDateTime.now(), expiresAt).toMinutes() / 60.0));
        if (hours >= 48) {
            long days = Math.round(hours / 24.0);
            context.setVariable("validityFr", days + " jours");
            context.setVariable("validityEn", days + " days");
        } else {
            context.setVariable("validityFr", hours + (hours == 1 ? " heure" : " heures"));
            context.setVariable("validityEn", hours + (hours == 1 ? " hour" : " hours"));
        }
        sendHtmlEmail(email, subject, "password-link-email", context);
    }
}
