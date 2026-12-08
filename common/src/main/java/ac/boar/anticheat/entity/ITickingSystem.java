package ac.boar.anticheat.entity;

// A system of EntitySystems, as the client's ITickingSystem (ITickingSystem::singleTick 10c583348).
@FunctionalInterface
public interface ITickingSystem {
    void singleTick(EntityRegistry registry, EntityContext entity);
}
