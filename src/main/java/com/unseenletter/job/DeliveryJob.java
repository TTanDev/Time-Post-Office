package com.unseenletter.job;

import com.unseenletter.entity.Letter;
import com.unseenletter.service.LetterDeliveryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

@Component
public class DeliveryJob {

    private static final Logger logger = LoggerFactory.getLogger(DeliveryJob.class);

    private final LetterDeliveryService letterDeliveryService;
    private final AtomicBoolean running = new AtomicBoolean(false);

    public DeliveryJob(LetterDeliveryService letterDeliveryService) {
        this.letterDeliveryService = letterDeliveryService;
    }

    @Scheduled(cron = "*/30 * * * * *")
    public void deliverLetters() {
        if (!running.compareAndSet(false, true)) {
            logger.debug("Delivery job already running, skipping this tick");
            return;
        }
        logger.debug("Delivery job started");

        try {
            List<Letter> lettersToDeliver = letterDeliveryService.getLettersToDeliver();

            if (lettersToDeliver.isEmpty()) {
                logger.debug("No letters to deliver");
                return;
            }

            int delivered = 0;
            for (Letter letter : lettersToDeliver) {
                try {
                    logger.info("Delivering letter: key={}, target={}", letter.getLetterKey(), letter.getTargetEmail());
                    letterDeliveryService.deliverLetter(letter);
                    delivered++;
                    logger.info("Delivered: key={}", letter.getLetterKey());
                } catch (Exception e) {
                    logger.error("Delivery failed: key={}, error={}", letter.getLetterKey(), e.getMessage());
                }
            }

            logger.info("Delivery job done, {}/{} letters delivered", delivered, lettersToDeliver.size());
        } catch (Exception e) {
            logger.error("Delivery job error: {}", e.getMessage());
        } finally {
            running.set(false);
        }
    }
}
