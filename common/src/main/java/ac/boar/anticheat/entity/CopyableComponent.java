package ac.boar.anticheat.entity;

// A component that a snapshot copies.
// copy returns an instance that shares no mutable value with this one. copyFrom writes the values of source into this instance, so the references that other code keeps to it stay valid.
public interface CopyableComponent<T extends CopyableComponent<T>> {
    T copy();

    void copyFrom(T source);
}
