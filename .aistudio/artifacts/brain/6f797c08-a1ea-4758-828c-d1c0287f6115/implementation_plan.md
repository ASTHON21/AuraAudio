# Implementation Plan - Sanctuary Layout Optimization & Custom Folders

Refactor the **Sanctuary** player interface into a clean, compact single-viewport layout to completely prevent vertical scrolling, and restructure the **Index** categorization from fixed tags (Favorites, Lossless) to a dynamic **ALL + Custom Folder** system with independent queue loop playback.

---

## User Review & Critical Decisions

> [!IMPORTANT]
> The user confirmed the following requirements:
> 1. **Sanctuary Screen (Zero-scroll)**: Adopt a compact visualizer layout with tightly integrated player controls visible on screen without requiring vertical scroll on both tablet and phone screens.
> 2. **Index Categorization**: Remove `Favorites` and `Lossless`. Replace with `ALL` (shows all tracks added to the app) and dynamic **Custom Folders** (created by user, e.g., "Acoustic", "Favorites", "Night Vibes").
> 3. **Non-destructive Folder Association**: Adding a track to a folder does not duplicate the file or remove it from `ALL`; it merely tags or associates the same audio entity to the folder.
> 4. **Track Options (3-dots Menu)**: User can choose "Add to Folder" (or create a new folder on the fly) from the track overflow menu.
> 5. **Queue Scope & Loop Playback**: When playing from `ALL`, previous/next and loop modes repeat across `ALL`. When playing from within a specific folder, previous/next and loop modes repeat strictly across that folder's tracks.

---

## 1. Overview & Core Concept

1. **Compact Sanctuary Viewport**:
   - Reduce the oversized `aspectRatio(1f)` visualizer canvas that currently consumes over 360dp–400dp height on tablets and phones.
   - Constrain the artwork/visualizer height dynamically (e.g., 180dp–220dp on phones, compact centered soundstage on tablets) and reduce excessive padding/margins.
   - Position metadata, hairline scrubber, and transport controls comfortably within the visible screen area above the bottom navigation bar.

2. **Custom Folder & Playlist System**:
   - Introduce `FolderEntity` and `TrackFolderCrossRefEntity` in Room Database (or folder assignment mapping).
   - In **Index**, display `ALL` as the primary tab, accompanied by dynamic user-created folder chips/tabs and a `+ Folder` creation trigger.
   - Inside the track 3-dot bottom sheet (`TrackContextModalSheet`), add an "Add to Folder / Remove from Folder" action.
   - Introduce an active playback context (`PlaybackQueueScope.ALL` vs `PlaybackQueueScope.FOLDER(folderId)`), so shuffling, skipping, and repeat looping remain confined to the active folder when playing from a folder.

---

## 2. User Experience & Visual Design

### Sanctuary Screen (Zero Scroll)
- **Top Header**: Minimalist title and telemetry badge, aligned horizontally with quick import actions.
- **Compact Soundstage Canvas**:
  - `rounded-xl` (`16dp` radius) container with a height of `160dp–200dp` (instead of 360dp square), showing album cover or ambient acoustic spectrum bars with zero vertical overflow.
- **Track Metadata**:
  - Track Title (`HeadlineSm`/`HeadlineMd`) and Artist/Album (`BodyMd`) with lossless/bitrate badge in a tight vertical stack.
- **Hairline Scrubber & Timestamps**:
  - Retains the 3dp sleek slider with tabular numbers.
- **Playback Controls**:
  - Primary 56dp–64dp circular Play/Pause anchor and 44dp secondary transports (Shuffle, Previous, Next, Repeat).
  - All elements fit seamlessly on screen without vertical scrollbars or cutoffs.

### Index Screen (All + Folders)
- **Filter Bar**:
  - Replaces `ALL TRACKS`, `FAVORITES`, `LOSSLESS` with:
    - `ALL` (with count, e.g. `ALL (7)`)
    - Dynamic folder chips (e.g. `[📁 Focus (3)]`, `[📁 Classics (4)]`)
    - `+ New Folder` button with Dawn Azure accent.
- **Folder Management**:
  - Long-press or option button on folder chip allows renaming or deleting the folder (deleting folder does NOT delete underlying tracks).
- **Track 3-Dot Menu**:
  - Replaces "Mark as Favorite" with "Add to Folder" (opens a folder selection dialog/sheet with multi-select or single-tap toggle).

---

## 3. Technical Architecture & Database Strategy

```
┌────────────────────────────────────────────────────────┐
│                   Aura Room Database                   │
│                                                        │
│  ┌────────────────────┐       ┌──────────────────────┐ │
│  │ AudioTrackEntity   │       │ FolderEntity         │ │
│  │ - id (PK)          │◄───┐  │ - id (PK)            │ │
│  │ - title, uri, etc. │    │  │ - name, createdAt    │ │
│  └────────────────────┘    │  └──────────────────────┘ │
│                            │              ▲            │
│               ┌────────────┴──────────────┴┐           │
│               │ TrackFolderCrossRefEntity  │           │
│               │ - trackId (FK)             │           │
│               │ - folderId (FK)            │           │
│               └────────────────────────────┘           │
└────────────────────────────────────────────────────────┘
                            ▲
                            │ Flow<List<Track>>, Flow<List<Folder>>
┌───────────────────────────┴────────────────────────────┐
│                    AudioRepository                     │
└────────────────────────────────────────────────────────┘
                            ▲
                            │ StateFlow
┌───────────────────────────┴────────────────────────────┐
│                  AuraPlayerViewModel                   │
│  - playbackScope: ALL | FOLDER(folderId)               │
│  - getActiveQueue(): List<AudioTrackEntity>            │
│  - repeat & shuffle applied to getActiveQueue()        │
└────────────────────────────────────────────────────────┘
                            ▲
              ┌─────────────┴─────────────┐
              │                           │
  ┌───────────────────────┐   ┌───────────────────────┐
  │ SanctuaryPlayerScreen │   │   TrackIndexScreen    │
  │ (Compact zero-scroll) │   │ (ALL + Folder Tabs)   │
  └───────────────────────┘   └───────────────────────┘
```

---

## 4. Step-by-Step Implementation Strategy

1. **Data Layer (`FolderEntity`, `TrackFolderCrossRefEntity`, `AuraDatabase`)**:
   - Create `FolderEntity(id, name, createdAt)`.
   - Create `TrackFolderCrossRef(trackId, folderId)`.
   - Update `AuraDatabase` (version increment, schema migrations).
   - Add DAO queries:
     - `getAllFolders(): Flow<List<FolderEntity>>`
     - `getTracksForFolder(folderId): Flow<List<AudioTrackEntity>>`
     - `addTrackToFolder(trackId, folderId)`
     - `removeTrackFromFolder(trackId, folderId)`
     - `createFolder(name): Long`
     - `deleteFolder(folderId)`

2. **ViewModel Layer (`AuraPlayerViewModel`)**:
   - Remove `TrackFilter.FAVORITES` and `TrackFilter.LOSSLESS`.
   - Add `selectedFolderId: Long?` (null = ALL).
   - Introduce `playbackQueueScope`: when a user taps a song in a folder, `playbackQueueScope` is locked to that folder; when tapped in ALL, it is locked to ALL.
   - Adjust `skipNext()`, `skipPrevious()`, and `handleTrackCompletion()` to resolve next/previous tracks strictly within the active queue scope.

3. **UI - Sanctuary Screen (`SanctuaryPlayerScreen.kt`)**:
   - Refactor layout sizing:
     - Eliminate forced `fillMaxSize()` scrolling on medium/large devices.
     - Constrain artwork canvas height to `180.dp–220.dp` with rounded-xl corners so it never exceeds available viewport height.
     - Ensure the transport controls and scrubber are always visible on-screen above the navigation bar without scrolling.

4. **UI - Index Screen & Sheets (`TrackIndexScreen.kt`, `AuraModalSheets.kt`)**:
   - Render `ALL` and dynamic folder pills with an `+ Add Folder` chip.
   - Add `FolderCreateDialog` / modal sheet to enter a folder name.
   - Update `TrackContextModalSheet` to include "Add to Folder" which opens a sheet displaying all user folders with toggle checkboxes.
   - Add folder options (rename/delete folder) when viewing a folder.

5. **Build & Test Verification**:
   - Run `compile_applet` to verify compilation and Android architecture constraints.
   - Validate UI layout on both phone and tablet viewports to verify zero vertical scroll in Sanctuary.
