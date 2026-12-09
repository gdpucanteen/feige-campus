package com.feige.v2.commerce.domain.trade;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import com.feige.v2.commerce.domain.support.Invariant;
import com.feige.v2.kernel.error.ErrorCode;

/** School-maintained public locations with explicit weekly local opening windows. */
public record SecondhandMeetingPolicy(long version, boolean enabled, String timeZone, List<Place> places,
                                      boolean privateReschedulingAllowed) {
    public static final int MAX_PLACES = 24;
    public static final int MAX_WINDOWS = 14;
    public static final int SLOT_MINUTES = 30;
    public static final int SLOT_LIMIT = 48;
    private static final int MAX_DAYS = 14;
    private static final int DAY_MINUTES = 1440;
    private static final DateTimeFormatter DISPLAY = DateTimeFormatter.ofPattern("MM-dd HH:mm xxx");

    public SecondhandMeetingPolicy {
        Invariant.check(version >= 0 && timeZone != null && ZoneId.getAvailableZoneIds().contains(timeZone),
                ErrorCode.VALIDATION_FAILED, "面交时区必须使用 IANA 时区标识");
        Invariant.check(places != null && places.size() <= MAX_PLACES && places.stream().noneMatch(java.util.Objects::isNull)
                        && places.stream().map(Place::code).distinct().count() == places.size(),
                ErrorCode.VALIDATION_FAILED, "每校最多维护 24 个面交点，地点编号不可重复");
        places = List.copyOf(places);
    }

    public static SecondhandMeetingPolicy disabled() {
        return new SecondhandMeetingPolicy(0, false, "Asia/Shanghai", List.of());
    }

    public SecondhandMeetingPolicy(long version, boolean enabled, String timeZone, List<Place> places) {
        this(version, enabled, timeZone, places, true);
    }

    public List<Place> publicPlaces() {
        return enabled ? places.stream().filter(Place::enabled).toList() : List.of();
    }

    public List<Slot> slots(String code, Instant now) {
        Place place = availablePlace(code)
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("面交点不存在或未开放"));
        ZoneId zone = ZoneId.of(timeZone);
        LocalDate firstDay = now.atZone(zone).toLocalDate();
        Instant limit = now.plus(Duration.ofDays(MAX_DAYS));
        var slots = new ArrayList<Slot>();
        for (int day = 0; day <= MAX_DAYS && slots.size() < SLOT_LIMIT; day++) {
            LocalDate date = firstDay.plusDays(day);
            List<Slot> dateSlots = new ArrayList<>();
            for (OpeningWindow window : place.windows()) {
                if (window.dayOfWeek() != date.getDayOfWeek().getValue()) continue;
                for (int minute = window.openMinute(); minute < window.closeMinute(); minute += SLOT_MINUTES) {
                    var local = date.atStartOfDay().plusMinutes(minute);
                    for (var offset : zone.getRules().getValidOffsets(local)) {
                        Instant start = local.toInstant(offset);
                        if (start.isAfter(now) && !start.isAfter(limit)) {
                            dateSlots.add(new Slot(start, DISPLAY.format(start.atZone(zone))));
                        }
                    }
                }
            }
            dateSlots.sort(Comparator.comparing(Slot::at));
            slots.addAll(dateSlots.subList(0, Math.min(SLOT_LIMIT - slots.size(), dateSlots.size())));
        }
        return List.copyOf(slots);
    }

    public Place requireBookable(Selection selection, Instant now) {
        Invariant.check(version == selection.policyVersion(), ErrorCode.CONFLICT, "面交点设置已变更，请重新选择");
        Place place = availablePlace(selection.placeCode())
                .orElseThrow(() -> ErrorCode.CONFLICT.of("面交点已关闭，请重新选择"));
        Invariant.check(selection.at().isAfter(now) && !selection.at().isAfter(now.plus(Duration.ofDays(MAX_DAYS)))
                        && openAt(place, selection.at()), ErrorCode.CONFLICT, "面交时段已失效，请重新选择");
        return place;
    }

    public boolean stillAvailable(Snapshot snapshot) {
        return timeZone.equals(snapshot.timeZone()) && availablePlace(snapshot.placeCode())
                .filter(place -> place.name().equals(snapshot.placeName()) && place.location().equals(snapshot.location())
                        && place.campus().equals(snapshot.campus()) && openAt(place, snapshot.at()))
                .isPresent();
    }

    private boolean openAt(Place place, Instant start) {
        var local = start.atZone(ZoneId.of(timeZone));
        int minute = local.getHour() * 60 + local.getMinute();
        return local.getSecond() == 0 && local.getNano() == 0 && minute % SLOT_MINUTES == 0
                && place.windows().stream().anyMatch(window -> window.dayOfWeek() == local.getDayOfWeek().getValue()
                        && minute >= window.openMinute() && minute < window.closeMinute());
    }

    private Optional<Place> availablePlace(String code) {
        return publicPlaces().stream().filter(place -> place.code().equals(code)).findFirst();
    }

    public record Place(String code, String campus, String name, String location, boolean enabled,
                        List<OpeningWindow> windows) {
        public Place {
            requireCode(code);
            campus = requireText(campus, 36);
            name = requireText(name, 64);
            location = requireText(location, 120);
            if (windows == null || windows.size() > MAX_WINDOWS
                    || windows.stream().anyMatch(java.util.Objects::isNull) || (enabled && windows.isEmpty())) {
                throw ErrorCode.VALIDATION_FAILED.of("启用的面交点需要开放时间，每个地点最多 14 段");
            }
            windows = List.copyOf(windows.stream().sorted(Comparator.comparing(OpeningWindow::dayOfWeek)
                    .thenComparing(OpeningWindow::openMinute)).toList());
            for (int i = 1; i < windows.size(); i++) {
                OpeningWindow previous = windows.get(i - 1);
                OpeningWindow next = windows.get(i);
                Invariant.check(previous.dayOfWeek() != next.dayOfWeek() || previous.closeMinute() <= next.openMinute(),
                        ErrorCode.VALIDATION_FAILED, "同一天的面交开放时段不可重叠");
            }
        }
    }

    public record OpeningWindow(int dayOfWeek, int openMinute, int closeMinute) {
        public OpeningWindow {
            Invariant.check(dayOfWeek >= 1 && dayOfWeek <= 7 && openMinute >= 0 && closeMinute <= DAY_MINUTES
                            && closeMinute > openMinute && openMinute % SLOT_MINUTES == 0
                            && closeMinute % SLOT_MINUTES == 0, ErrorCode.VALIDATION_FAILED,
                    "每周时段需在当天内，以 30 分钟为单位，跨午夜拆成两段");
        }
    }

    public record Selection(String placeCode, long policyVersion, Instant at) {
        public Selection {
            requireCode(placeCode);
            Invariant.check(policyVersion > 0 && at != null, ErrorCode.VALIDATION_FAILED, "请重新选择面交点及时段");
        }
    }

    public record Slot(Instant at, String localLabel) { }

    public record Snapshot(String placeCode, String campus, String placeName, String location, String timeZone,
                           Instant at, long policyVersion) { }

    private static void requireCode(String code) {
        Invariant.check(code != null && code.matches("[A-Z][A-Z0-9_-]{0,31}"), ErrorCode.VALIDATION_FAILED,
                "面交点编号须以大写字母开头，最多 32 个字符");
    }

    private static String requireText(String value, int maxLength) {
        Invariant.check(value != null && !value.isBlank() && value.strip().length() <= maxLength,
                ErrorCode.VALIDATION_FAILED, "面交点名称、校区或位置说明不合规");
        return value.strip();
    }
}
