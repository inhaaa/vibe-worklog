package kr.tna.org;

record AppointmentNote(String text, String auditReason) {
    static AppointmentNote optional(String input, String auditDescription) {
        return input == null || input.isBlank() ? new AppointmentNote(null, auditDescription) : required(input, "비고");
    }

    static AppointmentNote required(String input, String label) {
        String text = OrgCommands.requiredText(input, 500, label);
        return new AppointmentNote(text, text);
    }

    boolean provided() { return text != null; }
}
