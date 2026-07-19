package com.jipbyul.api.admin;

import com.jipbyul.api.admin.application.api.ManualAnnouncementCommand;
import com.jipbyul.api.admin.application.api.ManualAnnouncementQueueView;
import com.jipbyul.api.admin.application.service.ManualAnnouncementService;
import java.time.OffsetDateTime;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 내부용 — 운영자가 SH 공공임대 공고를 수동 등록한다. */
@RestController
@RequestMapping("/internal/admin/announcement")
public class AnnouncementAdminController {

    private final ManualAnnouncementService service;

    public AnnouncementAdminController(ManualAnnouncementService service) {
        this.service = service;
    }

    @PostMapping
    public QueueItem enqueue(
            @RequestBody AnnouncementCommand command,
            @RequestParam(defaultValue = "false") boolean draft) {
        return response(service.enqueue(applicationCommand(command), draft));
    }

    @PostMapping("/{id}/publish")
    public QueueItem publish(@PathVariable long id) {
        return response(service.publish(id));
    }

    @GetMapping
    public List<QueueItem> list(@RequestParam(defaultValue = "20") int limit) {
        return service.list(limit).stream().map(AnnouncementAdminController::response).toList();
    }

    private static ManualAnnouncementCommand applicationCommand(AnnouncementCommand command) {
        return new ManualAnnouncementCommand(
                command.title(),
                command.supplyType(),
                command.guName(),
                command.dongName(),
                command.applyStart(),
                command.applyEnd(),
                command.winnerDate(),
                command.contractDate(),
                command.sourceUrl(),
                mapUnits(command.units()),
                command.regions(),
                command.recruitmentType(),
                command.targetGroups(),
                command.publishedDate(),
                command.noticeStatus(),
                mapSites(command.sites()),
                mapAttachments(command.attachments()));
    }

    private static List<ManualAnnouncementCommand.Unit> mapUnits(List<Unit> units) {
        if (units == null) {
            return null;
        }
        return units.stream()
                .map(unit -> unit == null
                        ? null
                        : new ManualAnnouncementCommand.Unit(
                                unit.houseType(),
                                unit.areaM2(),
                                unit.supplyCount(),
                                unit.supplyAmountManwon()))
                .toList();
    }

    private static List<ManualAnnouncementCommand.Site> mapSites(List<Site> sites) {
        if (sites == null) {
            return null;
        }
        return sites.stream()
                .map(site -> site == null
                        ? null
                        : new ManualAnnouncementCommand.Site(
                                site.sourceSiteRef(),
                                site.siteKind(),
                                site.name(),
                                site.address(),
                                site.guName(),
                                site.dongName(),
                                mapOfferings(site.offerings())))
                .toList();
    }

    private static List<ManualAnnouncementCommand.Offering> mapOfferings(List<Offering> offerings) {
        if (offerings == null) {
            return null;
        }
        return offerings.stream()
                .map(offering -> offering == null
                        ? null
                        : new ManualAnnouncementCommand.Offering(
                                offering.targetGroup(),
                                offering.houseType(),
                                offering.areaM2(),
                                offering.totalCount(),
                                offering.supplyCount(),
                                offering.waitlistCount(),
                                offering.depositMinWon(),
                                offering.depositMaxWon(),
                                offering.monthlyRentMinWon(),
                                offering.monthlyRentMaxWon(),
                                offering.termsText()))
                .toList();
    }

    private static List<ManualAnnouncementCommand.Attachment> mapAttachments(
            List<Attachment> attachments) {
        if (attachments == null) {
            return null;
        }
        return attachments.stream()
                .map(attachment -> attachment == null
                        ? null
                        : new ManualAnnouncementCommand.Attachment(
                                attachment.fileType(),
                                attachment.fileName(),
                                attachment.fileUrl()))
                .toList();
    }

    private static QueueItem response(ManualAnnouncementQueueView view) {
        return new QueueItem(
                view.id(),
                view.status(),
                view.announcementId(),
                view.message(),
                view.requestedAt(),
                view.processedAt(),
                view.title(),
                view.supplyType(),
                view.guName());
    }

    public record AnnouncementCommand(
            String title,
            String supplyType,
            String guName,
            String dongName,
            String applyStart,
            String applyEnd,
            String winnerDate,
            String contractDate,
            String sourceUrl,
            List<Unit> units,
            List<String> regions,
            String recruitmentType,
            List<String> targetGroups,
            String publishedDate,
            String noticeStatus,
            List<Site> sites,
            List<Attachment> attachments) {}

    public record Unit(String houseType, Double areaM2, Integer supplyCount, Long supplyAmountManwon) {}

    public record Site(
            String sourceSiteRef,
            String siteKind,
            String name,
            String address,
            String guName,
            String dongName,
            List<Offering> offerings) {}

    public record Offering(
            String targetGroup,
            String houseType,
            Double areaM2,
            Integer totalCount,
            Integer supplyCount,
            Integer waitlistCount,
            Long depositMinWon,
            Long depositMaxWon,
            Long monthlyRentMinWon,
            Long monthlyRentMaxWon,
            String termsText) {}

    public record Attachment(String fileType, String fileName, String fileUrl) {}

    public record QueueItem(
            long id,
            String status,
            Long announcementId,
            String message,
            OffsetDateTime requestedAt,
            OffsetDateTime processedAt,
            String title,
            String supplyType,
            String guName) {}
}
