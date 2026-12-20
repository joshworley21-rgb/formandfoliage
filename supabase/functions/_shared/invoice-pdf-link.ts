// A tappable "copy our bank details" button stamped onto an invoice PDF as it's
// served from the invoice link. The app draws its PDFs with Android's
// PdfDocument, which can't make links, so the server adds one here instead:
// that way every invoice gets it, old ones included, and the app is unchanged.
//
// The button sits in the strip just above the footer. The app never draws
// there (InvoicePdf.kt keeps FOOTER_SPACE clear above the footer rule), so it
// can't cover anything. It goes on the last page, where the bank details are.
import { PDFDocument, PDFName, PDFString, rgb, StandardFonts } from "npm:pdf-lib@1.17.1";

const MARGIN = 44; // InvoicePdf.MARGIN
const GREEN = rgb(47 / 255, 107 / 255, 65 / 255); // InvoicePdf.primary
const BAND = rgb(238 / 255, 242 / 255, 234 / 255); // InvoicePdf.bandColor

export const COPY_LINK_TEXT = "Paying by bank transfer? Tap here to copy our bank details";

/**
 * The PDF with the button linking to [url]. If the file can't be read, the
 * original comes back unchanged: the client still gets their invoice.
 */
export async function addCopyBankLink(pdf: Uint8Array, url: string): Promise<Uint8Array> {
  try {
    const doc = await PDFDocument.load(pdf, { updateMetadata: false });
    const pages = doc.getPages();
    const page = pages[pages.length - 1];
    if (!page) return pdf;
    const { width } = page.getSize();
    const font = await doc.embedFont(StandardFonts.HelveticaBold);

    // PDF y runs up from the bottom. The footer rule is at MARGIN + 12 from
    // the bottom and content stops 34pt above that, so the button goes between.
    const size = 8.5;
    const height = 18;
    const x = MARGIN;
    const y = MARGIN + 12 + 4; // top edge 78pt up: where content must stop
    const boxWidth = width - MARGIN * 2;

    page.drawRectangle({
      x,
      y,
      width: boxWidth,
      height,
      color: BAND,
      borderColor: GREEN,
      borderWidth: 0.75,
    });
    const textWidth = font.widthOfTextAtSize(COPY_LINK_TEXT, size);
    page.drawText(COPY_LINK_TEXT, {
      x: x + (boxWidth - textWidth) / 2,
      y: y + (height - size) / 2 + 1.5,
      size,
      font,
      color: GREEN,
    });

    const link = doc.context.register(
      doc.context.obj({
        Type: "Annot",
        Subtype: "Link",
        Rect: [x, y, x + boxWidth, y + height],
        Border: [0, 0, 0],
        A: { Type: "Action", S: "URI", URI: PDFString.of(url) },
      }),
    );
    const annots = page.node.lookup(PDFName.of("Annots"));
    if (annots && "push" in annots) {
      (annots as { push: (v: unknown) => void }).push(link);
    } else {
      page.node.set(PDFName.of("Annots"), doc.context.obj([link]));
    }
    return await doc.save({ useObjectStreams: false });
  } catch (error) {
    console.error("addCopyBankLink", error instanceof Error ? error.message : error);
    return pdf;
  }
}
