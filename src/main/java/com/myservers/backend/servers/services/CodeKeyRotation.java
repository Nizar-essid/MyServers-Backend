package com.myservers.backend.servers.services;

import com.myservers.backend.exceptions.ApiErrorException;
import com.myservers.backend.security.encryption_decryption.CodeCipher;
import com.myservers.backend.servers.repositories.CodeRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Rewrites every stored code with the active key of {@link CodeCipher}: legacy AES-CBC/ECB values and values
 * under a retired key. Runs in batches, one transaction each, and changes a row only if its value is still the
 * one read (compare-and-set), so a purchase or an edit made meanwhile is never overwritten. Safe to run again:
 * values already under the active key are skipped. A value that cannot be decrypted is left untouched and
 * reported.
 */
@Slf4j
@Service
public class CodeKeyRotation implements ApplicationRunner {

    static final int BATCH_SIZE = 200;
    private static final int MAX_REPORTED_IDS = 50;

    private final CodeRepository codes;
    private final CodeCipher cipher;
    private final TransactionTemplate transaction;
    private final boolean onStartup;
    private final ReentrantLock running = new ReentrantLock();

    public CodeKeyRotation(CodeRepository codes, CodeCipher cipher, PlatformTransactionManager transactions,
                           @Value("${security.codes.re-encrypt-on-startup:false}") boolean onStartup) {
        this.codes = codes;
        this.cipher = cipher;
        this.transaction = new TransactionTemplate(transactions);
        this.onStartup = onStartup;
    }

    /** {@code activeKey} null: no key ring yet, codes are still written in the legacy format. */
    public record Status(String activeKey, List<String> keys, long total, long current, long pending) {
    }

    /** {@code unreadableIds}: the first ones only; their values are left as they were. */
    public record Result(int reEncrypted, int unreadable, List<Long> unreadableIds, long pending) {
    }

    public Status status() {
        long total = codes.countEncryptedValues();
        long current = cipher.currentPrefix().map(prefix -> codes.countValuesLike(prefix + "%")).orElse(0L);
        return new Status(cipher.activeKeyId().orElse(null), List.copyOf(cipher.keyIds()), total, current, total - current);
    }

    public Result reEncrypt() {
        String prefix = cipher.currentPrefix().orElseThrow(() -> new ApiErrorException(HttpStatus.CONFLICT,
                "NO_ACTIVE_KEY", "Set CODES_KEYS and CODES_ACTIVE_KEY first"));
        if (!running.tryLock()) {
            throw ApiErrorException.conflict("ALREADY_RUNNING", "A re-encryption is already running");
        }
        try {
            int reEncrypted = 0;
            List<Long> unreadable = new ArrayList<>();
            long afterId = 0;
            while (true) {
                List<Object[]> rows = codes.findValuesNotLike(afterId, prefix + "%", PageRequest.of(0, BATCH_SIZE));
                if (rows.isEmpty()) {
                    break;
                }
                Integer done = transaction.execute(status -> rewrite(rows, unreadable));
                reEncrypted += done == null ? 0 : done;
                afterId = (Long) rows.get(rows.size() - 1)[0];
            }
            Status after = status();
            log.info("Codes re-encrypted with key '{}': {} rewritten, {} unreadable, {} still pending",
                    after.activeKey(), reEncrypted, unreadable.size(), after.pending());
            if (!unreadable.isEmpty()) {
                log.warn("Codes that could not be decrypted (left unchanged): {}", unreadable);
            }
            return new Result(reEncrypted, unreadable.size(),
                    List.copyOf(unreadable.subList(0, Math.min(unreadable.size(), MAX_REPORTED_IDS))), after.pending());
        } finally {
            running.unlock();
        }
    }

    private int rewrite(List<Object[]> rows, List<Long> unreadable) {
        int done = 0;
        for (Object[] row : rows) {
            Long id = (Long) row[0];
            String previous = (String) row[1];
            String plain;
            try {
                plain = cipher.decrypt(previous);
            } catch (CodeCipher.CodeDecryptionException e) {
                unreadable.add(id);
                continue;
            }
            done += codes.replaceValue(id, previous, cipher.encrypt(plain));
        }
        return done;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (onStartup && cipher.activeKeyId().isPresent()) {
            reEncrypt();
        }
    }
}
