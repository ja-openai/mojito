mod cldr;
#[rustfmt::skip]
#[allow(dead_code)]
mod cldr_plural_rules;
mod diagnostic;
mod formatter;
#[rustfmt::skip]
mod locale_direction_data;
mod locale_key;
mod model;
mod packed_catalog;
mod parser;

pub use cldr_plural_rules::cardinal_categories as cardinal_plural_categories;
pub use diagnostic::Diagnostic;
pub use formatter::{
    format_message, format_message_to_parts, format_message_to_parts_with_options,
    format_message_with_options, ArgumentValue, Arguments, BidiIsolation, FormatOptions,
    FormatResult, FormattedPart, FunctionCall, FunctionMatch, FunctionRegistry, FunctionSourceRef,
    PartsResult, RecoveryContext, RecoveryHandler,
};
pub use model::{
    AttributeValue, Declaration, Expression, ExpressionArg, FunctionRef, Markup, MessageModel,
    Pattern, PatternPart, VariableRef, Variant, VariantKey,
};
pub use packed_catalog::{CatalogRuntime, PackedCatalog};
pub use parser::{parse_to_model, ParseResult};

pub type Mf2ParseResult = ParseResult;
