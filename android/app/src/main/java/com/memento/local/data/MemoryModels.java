package com.memento.local.data;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Native Android domain models for Memento's local spatial memory store.
 * Compatible with v1/v2 records for lossless offline upgrade migration.
 */
public final class MemoryModels {
    public static final int MAX_PHOTO_EDGE = 640;
    public static final int MAX_PHOTO_BYTES = 96 * 1024; // 98,304 bytes (96 KiB)

    private MemoryModels() {
    }

    public enum LocationKind {
        HOME("home", "Home or building"),
        ROOM("room", "Room"),
        LANDMARK("landmark", "Landmark"),
        FURNITURE("furniture", "Furniture"),
        CONTAINER("container", "Container"),
        OTHER("other", "Other place");

        public final String wireValue;
        public final String label;

        LocationKind(String wireValue, String label) {
            this.wireValue = wireValue;
            this.label = label;
        }

        public static LocationKind fromWire(String raw) {
            if (raw == null) return OTHER;
            String normalized = raw.trim().toLowerCase(Locale.ROOT);
            for (LocationKind kind : values()) {
                if (kind.wireValue.equals(normalized)) return kind;
            }
            return OTHER;
        }
    }

    public static final class PhotoContext {
        public final String fileName;
        public final String mimeType;
        public final int width;
        public final int height;
        public final int bytes;
        public final String capturedAt;

        public PhotoContext(String fileName, String mimeType, int width, int height, int bytes, String capturedAt) {
            this.fileName = fileName;
            this.mimeType = mimeType;
            this.width = width;
            this.height = height;
            this.bytes = bytes;
            this.capturedAt = capturedAt;
        }
    }

    public static final class PlaceCover {
        public final PhotoContext photo;
        public final String confirmedAt;

        public PlaceCover(PhotoContext photo, String confirmedAt) {
            this.photo = photo;
            this.confirmedAt = confirmedAt;
        }
    }

    public static final class LocationRecord {
        public final String id;
        public final String name;
        public final LocationKind kind;
        public final String parentId; // nullable
        public final String createdAt;
        public final String updatedAt;
        public final PlaceCover cover; // nullable (compatible with legacy no-cover places)

        public LocationRecord(
                String id,
                String name,
                LocationKind kind,
                String parentId,
                String createdAt,
                String updatedAt,
                PlaceCover cover) {
            this.id = id;
            this.name = name;
            this.kind = kind == null ? LocationKind.OTHER : kind;
            this.parentId = (parentId == null || parentId.trim().isEmpty()) ? null : parentId.trim();
            this.createdAt = createdAt;
            this.updatedAt = updatedAt;
            this.cover = cover;
        }
    }

    public static final class ObjectRecord {
        public final String id;
        public final String name;
        public final List<String> aliases;
        public final String createdAt;
        public final String updatedAt;

        public ObjectRecord(
                String id,
                String name,
                List<String> aliases,
                String createdAt,
                String updatedAt) {
            this.id = id;
            this.name = name;
            this.aliases = aliases == null
                    ? Collections.emptyList()
                    : Collections.unmodifiableList(new ArrayList<>(aliases));
            this.createdAt = createdAt;
            this.updatedAt = updatedAt;
        }
    }

    public static final class PlacementRecord {
        public final String id;
        public final String objectId;
        public final String locationId;
        public final String note;
        public final String recordedAt;
        public final String provenance; // "command" | "form"
        public final PhotoContext photo; // nullable

        public PlacementRecord(
                String id,
                String objectId,
                String locationId,
                String note,
                String recordedAt,
                String provenance,
                PhotoContext photo) {
            this.id = id;
            this.objectId = objectId;
            this.locationId = locationId;
            this.note = note == null ? "" : note;
            this.recordedAt = recordedAt;
            this.provenance = "form".equals(provenance) ? "form" : "command";
            this.photo = photo;
        }
    }

    public static final class LocationNode {
        public final LocationRecord location;
        public final int depth;
        public final String path;
        public final List<String> pathNames;

        public LocationNode(LocationRecord location, int depth, String path, List<String> pathNames) {
            this.location = location;
            this.depth = depth;
            this.path = path;
            this.pathNames = Collections.unmodifiableList(pathNames);
        }
    }

    public enum RecallStatus {
        FOUND, UNKNOWN, AMBIGUOUS
    }

    public static final class RecallCandidate {
        public final String objectId;
        public final String name;

        public RecallCandidate(String objectId, String name) {
            this.objectId = objectId;
            this.name = name;
        }
    }

    public static final class RecallResult {
        public final RecallStatus status;
        public final ObjectRecord object;
        public final PlacementRecord placement;
        public final LocationRecord location;
        public final String locationPath;
        public final List<RecallCandidate> candidates;
        public final String queryObject;
        public final int placementCount;

        public RecallResult(
                RecallStatus status,
                ObjectRecord object,
                PlacementRecord placement,
                LocationRecord location,
                String locationPath,
                List<RecallCandidate> candidates,
                String queryObject,
                int placementCount) {
            this.status = status;
            this.object = object;
            this.placement = placement;
            this.location = location;
            this.locationPath = locationPath;
            this.candidates = candidates == null
                    ? Collections.emptyList()
                    : Collections.unmodifiableList(new ArrayList<>(candidates));
            this.queryObject = queryObject;
            this.placementCount = placementCount;
        }
    }

    public static final class MemorySnapshot {
        public final List<LocationRecord> locations;
        public final List<ObjectRecord> objects;
        public final List<PlacementRecord> placements;

        public MemorySnapshot(
                List<LocationRecord> locations,
                List<ObjectRecord> objects,
                List<PlacementRecord> placements) {
            this.locations = Collections.unmodifiableList(new ArrayList<>(locations));
            this.objects = Collections.unmodifiableList(new ArrayList<>(objects));
            this.placements = Collections.unmodifiableList(new ArrayList<>(placements));
        }

        public static MemorySnapshot empty() {
            return new MemorySnapshot(Collections.emptyList(), Collections.emptyList(), Collections.emptyList());
        }

        public LocationRecord findLocation(String id) {
            if (id == null) return null;
            for (LocationRecord loc : locations) {
                if (id.equals(loc.id)) return loc;
            }
            return null;
        }

        public ObjectRecord findObject(String id) {
            if (id == null) return null;
            for (ObjectRecord obj : objects) {
                if (id.equals(obj.id)) return obj;
            }
            return null;
        }

        public String locationPath(String locationId) {
            Map<String, LocationRecord> byId = new HashMap<>();
            for (LocationRecord loc : locations) byId.put(loc.id, loc);
            List<String> names = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            String current = locationId;
            while (current != null && !seen.contains(current)) {
                seen.add(current);
                LocationRecord loc = byId.get(current);
                if (loc == null) break;
                names.add(0, loc.name);
                current = loc.parentId;
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < names.size(); i++) {
                if (i > 0) sb.append(" → ");
                sb.append(names.get(i));
            }
            return sb.toString();
        }

        public List<LocationNode> flattenLocations() {
            Map<String, List<LocationRecord>> childrenByParent = new HashMap<>();
            List<LocationRecord> roots = new ArrayList<>();
            Map<String, LocationRecord> byId = new HashMap<>();
            for (LocationRecord loc : locations) byId.put(loc.id, loc);

            for (LocationRecord loc : locations) {
                if (loc.parentId == null || !byId.containsKey(loc.parentId)) {
                    roots.add(loc);
                } else {
                    childrenByParent.computeIfAbsent(loc.parentId, k -> new ArrayList<>()).add(loc);
                }
            }
            Comparator<LocationRecord> byName = (a, b) -> a.name.compareToIgnoreCase(b.name);
            roots.sort(byName);
            for (List<LocationRecord> kids : childrenByParent.values()) kids.sort(byName);

            List<LocationNode> out = new ArrayList<>();
            Set<String> visited = new HashSet<>();
            for (LocationRecord root : roots) {
                appendLocationNodes(root, 0, new ArrayList<>(), childrenByParent, visited, out);
            }
            return out;
        }

        private void appendLocationNodes(
                LocationRecord node,
                int depth,
                List<String> prefix,
                Map<String, List<LocationRecord>> childrenByParent,
                Set<String> visited,
                List<LocationNode> out) {
            if (!visited.add(node.id)) return;
            List<String> names = new ArrayList<>(prefix);
            names.add(node.name);
            StringBuilder path = new StringBuilder();
            for (int i = 0; i < names.size(); i++) {
                if (i > 0) path.append(" → ");
                path.append(names.get(i));
            }
            out.add(new LocationNode(node, depth, path.toString(), names));
            List<LocationRecord> kids = childrenByParent.get(node.id);
            if (kids != null) {
                for (LocationRecord child : kids) {
                    appendLocationNodes(child, depth + 1, names, childrenByParent, visited, out);
                }
            }
        }

        public List<PlacementRecord> objectPlacements(String objectId) {
            List<PlacementRecord> list = new ArrayList<>();
            for (PlacementRecord p : placements) {
                if (objectId.equals(p.objectId)) list.add(p);
            }
            list.sort((a, b) -> b.recordedAt.compareTo(a.recordedAt));
            return list;
        }

        public PlacementRecord latestPlacement(String objectId) {
            List<PlacementRecord> list = objectPlacements(objectId);
            return list.isEmpty() ? null : list.get(0);
        }

        public List<PlacementRecord> recentPlacements(int limit) {
            List<PlacementRecord> list = new ArrayList<>(placements);
            list.sort((a, b) -> b.recordedAt.compareTo(a.recordedAt));
            if (list.size() > limit) return list.subList(0, limit);
            return list;
        }

        /**
         * Returns this exact place's user-confirmed cover photo first; otherwise
         * the latest user-confirmed placement photo at this exact place (never a
         * stock photo or invented visual).
         */
        public PhotoContext effectivePlacePhoto(String locationId) {
            LocationRecord loc = findLocation(locationId);
            if (loc != null && loc.cover != null && loc.cover.photo != null) {
                return loc.cover.photo;
            }
            PlacementRecord newest = null;
            for (PlacementRecord p : placements) {
                if (locationId.equals(p.locationId) && p.photo != null) {
                    if (newest == null || p.recordedAt.compareTo(newest.recordedAt) > 0) {
                        newest = p;
                    }
                }
            }
            return newest == null ? null : newest.photo;
        }

        public int countObjectsCurrentlyAt(String locationId) {
            int count = 0;
            for (ObjectRecord obj : objects) {
                PlacementRecord latest = latestPlacement(obj.id);
                if (latest != null && locationId.equals(latest.locationId)) {
                    count++;
                }
            }
            return count;
        }

        public List<LocationRecord> childLocations(String parentId) {
            List<LocationRecord> kids = new ArrayList<>();
            for (LocationRecord loc : locations) {
                if (parentId.equals(loc.parentId)) kids.add(loc);
            }
            kids.sort((a, b) -> a.name.compareToIgnoreCase(b.name));
            return kids;
        }
    }
}
