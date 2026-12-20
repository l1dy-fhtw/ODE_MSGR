package at.fhtw.odemsgr.server;

import at.fhtw.odemsgr.model.GroupMessage;
import at.fhtw.odemsgr.model.MessageType;
import at.fhtw.odemsgr.model.SystemMessage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

public class GroupService {
    private static final Path GROUPS_FILE = Path.of("data", "groups.txt");
    private static final Map<String, Group> groups = load();

    private record Group(String admin, Set<String> members) {}

    static synchronized void handle(GroupMessage msg, ClientHandler client) {
        String user = client.getUsername();
        if (user == null) {
            return;
        }
        System.out.println("[GROUP] " + msg.formatForLog());
        String error = switch (msg.getType()) {
            case GROUP_CREATE -> create(msg.getGroup(), user);
            case GROUP_ADD -> add(msg.getGroup(), user, msg.getMember());
            case GROUP_REMOVE -> remove(msg.getGroup(), user, msg.getMember());
            default -> "Unknown group request";
        };
        if (error != null) {
            client.send(new SystemMessage(MessageType.ERROR, "SERVER", error, false, null));
        }
    }

    static synchronized void sendGroupsTo(ClientHandler client) {
        String user = client.getUsername();
        if (user == null) {
            return;
        }
        groups.forEach((name, group) -> {
            if (group.members().contains(user)) {
                client.send(new GroupMessage(name, group.admin(), new ArrayList<>(group.members())));
            }
        });
    }

    static synchronized List<String> getMembers(String name) {
        Group group = groups.get(name);
        return group == null ? List.of() : List.copyOf(group.members());
    }

    private static String create(String name, String user) {
        if (name == null || name.isBlank() || name.contains(";")) {
            return "Invalid group name";
        }
        if (groups.containsKey(name)) {
            return "Group name already taken";
        }
        groups.put(name, new Group(user, new TreeSet<>(Set.of(user))));
        save();
        sendUpdate(name, null);
        return null;
    }

    private static String add(String name, String user, String member) {
        String error = checkAdmin(name, user);
        if (error != null) {
            return error;
        }
        if (member == null || ServerMain.getClient(member) == null) {
            return "User is not online";
        }
        if (!groups.get(name).members().add(member)) {
            return member + " is already a member";
        }
        save();
        sendUpdate(name, null);
        return null;
    }

    private static String remove(String name, String user, String member) {
        String error = checkAdmin(name, user);
        if (error != null) {
            return error;
        }
        if (user.equals(member)) {
            return "The admin cannot be removed";
        }
        if (member == null || !groups.get(name).members().remove(member)) {
            return member + " is not a member";
        }
        save();
        sendUpdate(name, member);
        return null;
    }

    private static String checkAdmin(String name, String user) {
        Group group = groups.get(name);
        if (group == null || !group.members().contains(user)) {
            return "Group not found";
        }
        if (!group.admin().equals(user)) {
            return "Only the admin can do that";
        }
        return null;
    }

    private static void sendUpdate(String name, String removedMember) {
        Group group = groups.get(name);
        GroupMessage update = new GroupMessage(name, group.admin(), new ArrayList<>(group.members()));
        List<String> receivers = new ArrayList<>(group.members());
        if (removedMember != null) {
            receivers.add(removedMember);
        }
        for (String receiver : receivers) {
            ClientHandler client = ServerMain.getClient(receiver);
            if (client != null) {
                client.send(update);
            }
        }
    }

    private static Map<String, Group> load() {
        Map<String, Group> loaded = new HashMap<>();
        if (!Files.exists(GROUPS_FILE)) {
            return loaded;
        }
        try {
            for (String line : Files.readAllLines(GROUPS_FILE)) {
                String[] parts = line.split(";");
                if (parts.length >= 3) {
                    Set<String> members = new TreeSet<>(Arrays.asList(parts).subList(2, parts.length));
                    loaded.put(parts[0], new Group(parts[1], members));
                }
            }
        } catch (IOException e) {
            System.err.println("Could not read groups file: " + e.getMessage());
        }
        return loaded;
    }

    private static void save() {
        List<String> lines = new ArrayList<>();
        groups.forEach((name, group) -> lines.add(name + ";" + group.admin() + ";" + String.join(";", group.members())));
        try {
            Files.createDirectories(GROUPS_FILE.getParent());
            Files.write(GROUPS_FILE, lines);
        } catch (IOException e) {
            System.err.println("Could not save groups file: " + e.getMessage());
        }
    }
}
