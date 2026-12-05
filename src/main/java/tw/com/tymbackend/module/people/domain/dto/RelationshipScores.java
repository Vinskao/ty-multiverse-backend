package tw.com.tymbackend.module.people.domain.dto;

public record RelationshipScores(int love, int lust, int friendship, int hatred) {
    public static final RelationshipScores ZERO = new RelationshipScores(0, 0, 0, 0);
}
