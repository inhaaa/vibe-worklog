package kr.tna.org;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import kr.tna.org.EmployeePersonalDetailsData.Entry;
import kr.tna.org.EmployeePersonalDetailsData.EntryFields;
import kr.tna.org.EmployeePersonnelData.StatusHistory;
import kr.tna.org.EmployeePersonnelData.Stored;

final class PersonnelFieldChanges {
    record Field(String field, String before, String after) { }

    private static final Map<String, String> STATUS = Map.of(
            "WORKING", "재직", "ON_LEAVE", "휴직", "SUSPENDED", "정직", "UNKNOWN", "미등록");
    private static final Map<String, String> ADMISSION = Map.of(
            "NEW", "신입", "EXPERIENCED", "경력", "TRANSFER", "전입", "UNKNOWN", "미등록");
    private static final Map<String, String> EDUCATION_LEVEL = Map.of(
            "HIGH_SCHOOL", "고등학교", "ASSOCIATE", "전문학사", "BACHELOR", "학사", "MASTER", "석사",
            "DOCTORATE", "박사", "OTHER", "기타");
    private static final Map<String, String> EDUCATION_STATUS = Map.of(
            "ENROLLED", "재학", "GRADUATED", "졸업", "EXPECTED", "졸업예정", "ON_LEAVE", "휴학",
            "WITHDRAWN", "중퇴", "COMPLETED", "수료");
    private static final Set<String> RELATIONSHIP = Set.of("배우자", "자녀", "부모", "기타");

    private final List<Field> fields = new ArrayList<>();

    Map<String, Object> state(Map<String, ?> metadata) {
        var state = new LinkedHashMap<String, Object>(metadata);
        state.put("fields", List.copyOf(fields));
        return state;
    }

    void employee(OrgData.Employee before, OrgData.Employee after) {
        sensitive("한글성명", before.displayName(), after.displayName());
        value("입사일", before.joinedOn(), after.joinedOn());
        value("퇴사일", before.leftOn(), after.leftOn());
        value("활성 여부", before.active() ? "활성" : "비활성", after.active() ? "활성" : "비활성");
    }

    void personnel(Stored before, Stored after) {
        sensitive("생년월일", before == null ? null : before.birthDate(), after.birthDate());
        value("직급", before == null ? null : before.gradeName(), after.gradeName());
        value("직책", before == null ? null : before.positionName(), after.positionName());
        value("직무", before == null ? null : before.jobName(), after.jobName());
        sensitive("사진", before == null ? null : before.photoBytes(), after.photoBytes());
    }

    void status(StatusHistory before, EmployeePersonnelData.Form after) {
        value("재직 상태", before == null ? null : label(STATUS, before.employmentStatus()),
                label(STATUS, after.employmentStatus()));
        value("상태 적용일", before == null ? null : before.effectiveFrom(), after.effectiveFrom());
    }

    void details(EmployeePersonalDetailsData.Form before, EmployeePersonalDetailsData.Form after) {
        value("입사구분", label(ADMISSION, before.admissionType()), label(ADMISSION, after.admissionType()));
        value("인정경력 (개월)", before.recognizedMonths(), after.recognizedMonths());
        value("그룹입사일", before.groupJoinedOn(), after.groupJoinedOn());
        sensitive("영문성명", before.englishName(), after.englishName());
        sensitive("결혼여부", registeredCode(before.maritalStatus()), registeredCode(after.maritalStatus()));
        sensitive("결혼일자", before.marriedOn(), after.marriedOn());
        sensitive("보훈여부", registeredCode(before.veteranStatus()), registeredCode(after.veteranStatus()));
        sensitive("장애여부", registeredCode(before.disabilityStatus()), registeredCode(after.disabilityStatus()));
        sensitive("병역여부", registeredCode(before.militaryStatus()), registeredCode(after.militaryStatus()));
        sensitive("군별", before.militaryBranch(), after.militaryBranch());
        sensitive("휴대전화", before.mobilePhone(), after.mobilePhone());
        sensitive("우편번호", before.postalCode(), after.postalCode());
        sensitive("기본주소", before.address(), after.address());
        sensitive("상세주소", before.addressDetail(), after.addressDetail());
        sensitive("연락 이메일", before.contactEmail(), after.contactEmail());
    }

    void entry(Entry before, Entry after) {
        String kind = before == null ? after.kind() : before.kind();
        var oldFields = before == null ? EntryFields.EMPTY : before.fields();
        var newFields = after == null ? EntryFields.EMPTY : after.fields();
        String oldTitle = before == null ? null : before.title();
        String newTitle = after == null ? null : after.title();
        String oldDetail = before == null ? null : before.detail();
        String newDetail = after == null ? null : after.detail();
        switch (kind) {
            case "FAMILY" -> {
                if (knownRelationship(oldTitle) && knownRelationship(newTitle)) value("가족 관계", oldTitle, newTitle);
                else sensitive("가족 관계", oldTitle, newTitle);
                if (knownCount(oldDetail) && knownCount(newDetail)) value("기존 인원", oldDetail, newDetail);
                else sensitive("기존 가족 상세", oldDetail, newDetail);
                sensitive("가족 이름", oldFields.familyName(), newFields.familyName());
                sensitive("가족 생년월일", oldFields.familyBirthDate(), newFields.familyBirthDate());
            }
            case "EDUCATION" -> {
                sensitive("학교명", oldTitle, newTitle);
                value("학력구분", label(EDUCATION_LEVEL, oldFields.educationLevel()), label(EDUCATION_LEVEL, newFields.educationLevel()));
                sensitive("전공", oldFields.major(), newFields.major());
                value("학적상태", label(EDUCATION_STATUS, oldFields.educationStatus()), label(EDUCATION_STATUS, newFields.educationStatus()));
                sensitive("기존 상세", oldDetail, newDetail);
            }
            case "QUALIFICATION" -> {
                sensitive("자격명", oldTitle, newTitle);
                sensitive("발급기관", oldDetail, newDetail);
            }
            case "LANGUAGE" -> {
                sensitive("언어·시험명", oldTitle, newTitle);
                sensitive("등급 또는 점수", oldDetail, newDetail);
            }
            default -> { }
        }
        value(switch (kind) {
            case "EDUCATION" -> "입학일";
            case "QUALIFICATION", "LANGUAGE" -> "취득일";
            default -> "적용 시작일";
        }, before == null ? null : before.effectiveFrom(), after == null ? null : after.effectiveFrom());
        value(switch (kind) {
            case "EDUCATION" -> "졸업일";
            case "QUALIFICATION", "LANGUAGE" -> "만료일";
            default -> "종료일";
        }, before == null ? null : before.effectiveTo(), after == null ? null : after.effectiveTo());
    }

    private void value(String field, Object before, Object after) {
        if (!Objects.equals(before, after)) fields.add(new Field(field, Objects.toString(before, null), Objects.toString(after, null)));
    }

    private void sensitive(String field, Object before, Object after) {
        if (!Objects.deepEquals(before, after)) {
            fields.add(new Field(field, before == null ? null : "등록", after == null ? null : before == null ? "등록" : "변경"));
        }
    }

    private static String label(Map<String, String> labels, String value) {
        return value == null ? null : labels.getOrDefault(value, value);
    }

    private static String registeredCode(String code) { return "UNKNOWN".equals(code) ? null : code; }
    private static boolean knownRelationship(String value) { return value == null || RELATIONSHIP.contains(value); }
    private static boolean knownCount(String value) { return value == null || value.matches("[1-9][0-9]{0,9}명"); }
}
