package pumpup.common.types;

/// Marker for a type that renders itself via JTE. Reflection could auto-render without this marker,
/// at the cost of type safety.
public interface JTERenderable extends gg.jte.Content {

  //  String getTemplateName();
  //
  //  @Override
  //  default void writeTo(TemplateOutput output) {
  //    this.jteRender(output);
  //  }
  //
  //  void jteRender(TemplateOutput output);
}
