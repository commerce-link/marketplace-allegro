package pl.commercelink.marketplace.allegro;

import pl.commercelink.marketplace.api.InvoiceUpdate;
import pl.commercelink.marketplace.api.MarketplaceCatalog;
import pl.commercelink.marketplace.api.MarketplaceExportReport;
import pl.commercelink.marketplace.api.MarketplaceOffer;
import pl.commercelink.marketplace.api.MarketplaceOffers;
import pl.commercelink.marketplace.api.MarketplaceOrder;
import pl.commercelink.marketplace.api.MarketplaceProductCreation;
import pl.commercelink.marketplace.api.MarketplaceProvider;
import pl.commercelink.marketplace.api.MarketplaceReturns;
import pl.commercelink.marketplace.api.ShipmentUpdate;
import pl.commercelink.rest.client.RestApiWithRetry;

import java.util.List;
import java.util.Optional;

class AllegroMarketplaceProvider implements MarketplaceProvider {

    private final AllegroOrdersImport ordersImport;
    private final AllegroOrderLifecycleEventHandler lifecycleHandler;
    private final AllegroOfferExport offerExport;
    private final AllegroReturns returns;
    private final AllegroOffersListing offersListing;
    private final AllegroCatalog catalog;
    private final AllegroProductCreation productCreation;

    AllegroMarketplaceProvider(RestApiWithRetry restApi, String uploadUrl) {
        this.ordersImport = new AllegroOrdersImport(restApi);
        this.lifecycleHandler = new AllegroOrderLifecycleEventHandler(restApi);
        this.offerExport = new AllegroOfferExport(restApi);
        this.returns = new AllegroReturns(restApi);
        this.offersListing = new AllegroOffersListing(restApi);
        this.catalog = new AllegroCatalog(restApi);
        this.productCreation = new AllegroProductCreation(restApi, uploadUrl);
    }

    @Override
    public List<MarketplaceOrder> fetchOrders() {
        return ordersImport.fetchOrders();
    }

    @Override
    public void exportOffers(List<MarketplaceOffer> toPublish, List<MarketplaceOffer> toRemove) {
        offerExport.export(toPublish, toRemove, (productId, reasonCode, message) -> {
        });
    }

    @Override
    public void exportOffers(List<MarketplaceOffer> toPublish, List<MarketplaceOffer> toRemove,
                             MarketplaceExportReport report) {
        offerExport.export(toPublish, toRemove, report);
    }

    @Override
    public void acceptOrder(String externalOrderId) {
        lifecycleHandler.acceptOrder(externalOrderId);
    }

    @Override
    public void shipOrder(String externalOrderId, ShipmentUpdate update) {
        lifecycleHandler.shipOrder(externalOrderId, update);
    }

    @Override
    public void cancelOrder(String externalOrderId) {
        lifecycleHandler.cancelOrder(externalOrderId);
    }

    @Override
    public void updateInvoice(String externalOrderId, InvoiceUpdate update) {
    }

    @Override
    public Optional<MarketplaceReturns> returns() {
        return Optional.of(returns);
    }

    @Override
    public Optional<MarketplaceOffers> offers() {
        return Optional.of(offersListing);
    }

    @Override
    public Optional<MarketplaceCatalog> catalog() {
        return Optional.of(catalog);
    }

    @Override
    public Optional<MarketplaceProductCreation> productCreation() {
        return Optional.of(productCreation);
    }
}
