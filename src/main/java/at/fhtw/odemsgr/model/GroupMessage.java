package at.fhtw.odemsgr.model;

import java.util.List;

public class GroupMessage extends Message {
    private static final long serialVersionUID = 1L;

    private final String member;
    private final String admin;
    private final List<String> members;

    public GroupMessage(MessageType type, String sender, String group, String member) {
        super(type, sender, group);
        this.member = member;
        this.admin = null;
        this.members = null;
    }

    public GroupMessage(String group, String admin, List<String> members) {
        super(MessageType.GROUP_UPDATE, "SERVER", group);
        this.member = null;
        this.admin = admin;
        this.members = List.copyOf(members);
    }

    public String getGroup() { return receiver; }
    public String getMember() { return member; }
    public String getAdmin() { return admin; }
    public List<String> getMembers() { return members; }

    @Override
    public String formatForLog() {
        if (type == MessageType.GROUP_UPDATE) {
            return "[" + type + "] " + receiver + " admin=" + admin + " members=" + members;
        }
        return "[" + type + "] " + sender + " -> " + receiver + (member == null ? "" : " (" + member + ")");
    }
}
