package dr.dev.scoretuneapi.project.service;

import dr.dev.scoretuneapi.artist.model.Artist;
import dr.dev.scoretuneapi.artist.model.ArtistType;
import dr.dev.scoretuneapi.artist.persistence.ArtistDao;
import dr.dev.scoretuneapi.project.model.ProjectCategory;
import dr.dev.scoretuneapi.project.model.ProjectType;
import dr.dev.scoretuneapi.project.model.ProjectZone;
import dr.dev.scoretuneapi.project.model.dto.ArtistSummaryDto;
import dr.dev.scoretuneapi.project.model.dto.ProjectDto;
import dr.dev.scoretuneapi.project.model.dto.ProjectRequestDto;
import dr.dev.scoretuneapi.project.model.dto.TrackDto;
import dr.dev.scoretuneapi.project.model.dto.TrackRequestDto;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Reads projects back from a real database (DRD-67): mocked DAOs cannot catch
 * tracks duplicated by the query that loads a project.
 */
@SpringBootTest
@Transactional
class ProjectServiceIntegrationTest {

    @Autowired
    private ProjectService projectService;

    @Autowired
    private ArtistDao artistDao;

    @Autowired
    private EntityManager entityManager;

    @Test
    void givenSingleWithSeveralMainArtists_whenGetProjectById_thenReturnTrackOnce() {
        Artist first = createArtist();
        Artist second = createArtist();
        Artist guest = createArtist();
        TrackRequestDto track = new TrackRequestDto(
                1, "Track", List.of(first.getId(), second.getId()), List.of(guest.getId()));

        ProjectDto project = reload(createProject(ProjectType.SINGLE, List.of(first, second), List.of(track)));

        assertThat(project.tracks()).hasSize(1);
        TrackDto loaded = project.tracks().getFirst();
        assertThat(loaded.interpreters()).extracting(ArtistSummaryDto::id)
                .containsExactlyInAnyOrder(first.getId(), second.getId());
        assertThat(loaded.featurings()).extracting(ArtistSummaryDto::id)
                .containsExactly(guest.getId());
    }

    @Test
    void givenAlbumWithThreeMainArtists_whenGetProjectById_thenReturnTracksOnceInOrder() {
        List<Artist> artists = List.of(createArtist(), createArtist(), createArtist());
        List<TrackRequestDto> tracks = new ArrayList<>(tracks(10, artists.getFirst()));
        Collections.reverse(tracks);

        ProjectDto project = reload(createProject(ProjectType.ALBUM, artists, tracks));

        assertThat(project.tracks()).extracting(TrackDto::trackNumber)
                .containsExactly(1, 2, 3, 4, 5, 6, 7, 8, 9, 10);
    }

    @Test
    void givenProjectWithZeroOrOneMainArtist_whenGetProjectById_thenTracklistUnchanged() {
        Artist artist = createArtist();

        ProjectDto withoutMainArtist = reload(createProject(ProjectType.EP, List.of(), tracks(3, artist)));
        ProjectDto withOneMainArtist = reload(createProject(ProjectType.EP, List.of(artist), tracks(3, artist)));

        assertThat(withoutMainArtist.tracks()).extracting(TrackDto::trackNumber).containsExactly(1, 2, 3);
        assertThat(withOneMainArtist.tracks()).extracting(TrackDto::trackNumber).containsExactly(1, 2, 3);
    }

    @Test
    void givenSingleWithTwoMainArtists_whenUpdateCover_thenStillOneTrack() {
        ProjectDto project = reload(createProject(
                ProjectType.SINGLE, List.of(createArtist(), createArtist()), tracks(1, createArtist())));

        ProjectRequestDto request = editRequest(project, project.type(), requestTracks(project.tracks()));
        projectService.updateProject(project.id(), withCover(request, "https://example.com/cover.jpg"));

        ProjectDto updated = reload(project.id());
        assertThat(updated.coverLink()).isEqualTo("https://example.com/cover.jpg");
        assertThat(updated.tracks()).hasSize(1);
    }

    @Test
    void givenAlbumWithTwoMainArtists_whenSaveWithoutChanges_thenTracklistUnchanged() {
        Artist interpreter = createArtist();
        Artist guest = createArtist();
        List<TrackRequestDto> tracks = List.of(
                new TrackRequestDto(1, "Intro", List.of(interpreter.getId()), List.of()),
                new TrackRequestDto(2, "Outro", List.of(interpreter.getId()), List.of(guest.getId())));
        ProjectDto project = reload(createProject(
                ProjectType.ALBUM, List.of(createArtist(), createArtist()), tracks));

        projectService.updateProject(
                project.id(), editRequest(project, project.type(), requestTracks(project.tracks())));

        assertThat(requestTracks(reload(project.id()).tracks())).isEqualTo(tracks);
    }

    @Test
    void givenEpWithTwoMainArtists_whenAddTrack_thenTracklistIsExact() {
        Artist interpreter = createArtist();
        ProjectDto project = reload(createProject(
                ProjectType.EP, List.of(createArtist(), createArtist()), tracks(4, interpreter)));

        List<TrackRequestDto> withAddedTrack = new ArrayList<>(requestTracks(project.tracks()));
        withAddedTrack.add(new TrackRequestDto(5, "Track 5", List.of(interpreter.getId()), List.of()));
        projectService.updateProject(project.id(), editRequest(project, ProjectType.EP, withAddedTrack));

        assertThat(reload(project.id()).tracks()).extracting(TrackDto::trackNumber)
                .containsExactly(1, 2, 3, 4, 5);
    }

    @Test
    void givenEpWithTwoMainArtists_whenRemoveMiddleTrack_thenRemainingTracksAreRenumbered() {
        ProjectDto project = reload(createProject(
                ProjectType.EP, List.of(createArtist(), createArtist()), tracks(4, createArtist())));

        List<TrackRequestDto> withRemovedTrack = new ArrayList<>(requestTracks(project.tracks()));
        withRemovedTrack.remove(1);
        projectService.updateProject(
                project.id(), editRequest(project, ProjectType.EP, renumber(withRemovedTrack)));

        assertThat(reload(project.id()).tracks())
                .extracting(TrackDto::trackNumber, TrackDto::name)
                .containsExactly(
                        tuple(1, "Track 1"),
                        tuple(2, "Track 3"),
                        tuple(3, "Track 4"));
    }

    @Test
    void givenEpWithTwoMainArtists_whenChangeTypeToAlbum_thenTracklistUnchanged() {
        ProjectDto project = reload(createProject(
                ProjectType.EP, List.of(createArtist(), createArtist()), tracks(4, createArtist())));

        projectService.updateProject(
                project.id(), editRequest(project, ProjectType.ALBUM, renumber(requestTracks(project.tracks()))));

        ProjectDto updated = reload(project.id());
        assertThat(updated.type()).isEqualTo(ProjectType.ALBUM);
        assertThat(updated.tracks()).extracting(TrackDto::trackNumber).containsExactly(1, 2, 3, 4);
    }

    @Test
    void givenSingleWithTwoMainArtists_whenChangeTypeToEp_thenStillOneTrack() {
        ProjectDto project = reload(createProject(
                ProjectType.SINGLE, List.of(createArtist(), createArtist()), tracks(1, createArtist())));

        projectService.updateProject(
                project.id(), editRequest(project, ProjectType.EP, renumber(requestTracks(project.tracks()))));

        ProjectDto updated = reload(project.id());
        assertThat(updated.type()).isEqualTo(ProjectType.EP);
        assertThat(updated.tracks()).hasSize(1);
    }

    private Artist createArtist() {
        return artistDao.save(Artist.Builder.anArtist()
                .withName("Artist " + UUID.randomUUID())
                .withType(ArtistType.ARTIST)
                .build());
    }

    private UUID createProject(ProjectType type, List<Artist> mainArtists, List<TrackRequestDto> tracks) {
        ProjectRequestDto request = new ProjectRequestDto(
                "Project " + UUID.randomUUID(),
                LocalDate.of(2026, 5, 20),
                type,
                ProjectCategory.HIP_HOP_RAP,
                ProjectZone.FR,
                null,
                mainArtists.stream().map(Artist::getId).toList(),
                tracks
        );
        return projectService.createProject(request).id();
    }

    /** Clears the persistence context so the project is read from the database, as in a new request. */
    private ProjectDto reload(UUID projectId) {
        entityManager.flush();
        entityManager.clear();
        return projectService.getProjectById(projectId);
    }

    private static List<TrackRequestDto> tracks(int count, Artist interpreter) {
        return IntStream.rangeClosed(1, count)
                .mapToObj(number -> new TrackRequestDto(
                        number, "Track " + number, List.of(interpreter.getId()), List.of()))
                .toList();
    }

    /** Builds the request the edit form sends, from the project it loaded. */
    private static ProjectRequestDto editRequest(ProjectDto project, ProjectType type, List<TrackRequestDto> tracks) {
        return new ProjectRequestDto(
                project.name(),
                project.releaseDate(),
                type,
                project.category(),
                project.zone(),
                project.coverLink(),
                project.artists().stream().map(ArtistSummaryDto::id).toList(),
                tracks
        );
    }

    private static ProjectRequestDto withCover(ProjectRequestDto request, String coverLink) {
        return new ProjectRequestDto(
                request.name(),
                request.releaseDate(),
                request.type(),
                request.category(),
                request.zone(),
                coverLink,
                request.artistIds(),
                request.tracks()
        );
    }

    private static List<TrackRequestDto> requestTracks(List<TrackDto> tracks) {
        return tracks.stream()
                .map(track -> new TrackRequestDto(
                        track.trackNumber(),
                        track.name(),
                        track.interpreters().stream().map(ArtistSummaryDto::id).toList(),
                        track.featurings().stream().map(ArtistSummaryDto::id).toList()))
                .toList();
    }

    /** Numbers tracks from 1, as the edit form does after an addition, a removal or a type change. */
    private static List<TrackRequestDto> renumber(List<TrackRequestDto> tracks) {
        return IntStream.range(0, tracks.size())
                .mapToObj(index -> new TrackRequestDto(
                        index + 1,
                        tracks.get(index).name(),
                        tracks.get(index).interpreterIds(),
                        tracks.get(index).featuringIds()))
                .toList();
    }
}
