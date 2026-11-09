package local.zeta.workspace;

public final class ScenarioRenamePlan {
    private final String source;
    private final String target;
    private final boolean directory;
    private final String scenario;

    ScenarioRenamePlan(String source, String target, boolean directory, String scenario) {
        this.source = source;
        this.target = target;
        this.directory = directory;
        this.scenario = scenario;
    }

    public String getSource() {
        return source;
    }

    public String getTarget() {
        return target;
    }

    public boolean isDirectory() {
        return directory;
    }

    public String getScenario() {
        return scenario;
    }
}